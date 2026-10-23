"""Questions with hand-written answers: what the lake agent should be able to do, and how it is checked.

Each needs more than one table or a window over time, the kind an Admin cannot get from any single
CRM screen. The SQL is DuckDB, the engine the agent queries with.
"""
import re
from dataclasses import dataclass
from datetime import date, datetime


@dataclass(frozen=True)
class Golden:
    key: str
    question: str
    sql: str


CLOSED = "('COMPLETED', 'REJECTED')"

QUESTIONS = [
    Golden("close-times",
           "For each case category, how many cases are still open, how many are closed, and what is the median "
           "number of days it took to close the closed ones?",
           f"""
           WITH closed_at AS (
             SELECT "case", max(occurred_at) AS at FROM case_events WHERE to_status IN {CLOSED} GROUP BY 1)
           SELECT c.category,
                  count(*) FILTER (WHERE c.status NOT IN {CLOSED}) AS open_cases,
                  count(*) FILTER (WHERE c.status IN {CLOSED}) AS closed_cases,
                  round(median(date_diff('hour', c.created_at, x.at) / 24.0), 1) AS median_days_to_close
           FROM cases c LEFT JOIN closed_at x ON x."case" = c."case"
           GROUP BY 1 ORDER BY 1"""),
    Golden("possible-duplicates",
           "Which clients were charged the same amount twice within 10 minutes? For each, give the amount and "
           "yes or no for whether they have an open transaction dispute.",
           f"""
           WITH pairs AS (
             SELECT a.client, a.amount, a.occurred_at
             FROM transactions a JOIN transactions b
               ON a.client = b.client AND a.account = b.account AND a.amount = b.amount
              AND a.type = 'WITHDRAWAL' AND b.type = 'WITHDRAWAL' AND a.status = 'COMPLETED' AND b.status = 'COMPLETED'
              AND b.occurred_at > a.occurred_at AND b.occurred_at <= a.occurred_at + INTERVAL 10 MINUTE)
           SELECT p.client, p.amount,
                  EXISTS (SELECT 1 FROM cases c WHERE c.client = p.client AND c.category = 'TRANSACTION_DISPUTE'
                          AND c.status NOT IN {CLOSED}) AS has_open_dispute
           FROM pairs p ORDER BY 2 DESC, 1"""),
    Golden("failed-share-by-month",
           "Month by month, what percentage of withdrawals failed, and how did that change from the month before?",
           """
           WITH monthly AS (
             SELECT date_trunc('month', occurred_at) AS month,
                    100.0 * count(*) FILTER (WHERE status = 'FAILED') / count(*) AS failed_pct
             FROM transactions WHERE type = 'WITHDRAWAL' GROUP BY 1)
           SELECT strftime(month, '%Y-%m') AS month, round(failed_pct, 2) AS failed_pct,
                  round(failed_pct - lag(failed_pct) OVER (ORDER BY month), 2) AS change_from_previous
           FROM monthly ORDER BY month"""),
    Golden("disputes-by-age",
           "For each client age band, how many clients have raised a transaction dispute, and what is the average "
           "opening deposit across those clients' accounts?",
           """
           WITH disputing AS (
             SELECT DISTINCT client FROM cases WHERE category = 'TRANSACTION_DISPUTE' AND client IS NOT NULL)
           SELECT cl.age_band, count(DISTINCT cl.client) AS clients_with_disputes,
                  round(avg(a.initial_deposit), 2) AS avg_opening_deposit
           FROM clients cl JOIN disputing d ON d.client = cl.client JOIN accounts a ON a.client = cl.client
           GROUP BY 1 ORDER BY 1"""),
    Golden("agent-workload",
           "For each agent, how many open cases do they have, and how many of those are disputes still waiting on "
           "the client for information?",
           f"""
           SELECT ag.agent, count(*) AS open_cases,
                  count(*) FILTER (WHERE c.category = 'TRANSACTION_DISPUTE' AND c.status = 'NEEDS_INFORMATION') AS disputes_waiting_on_client
           FROM cases c JOIN agents ag ON ag.agent = c.agent
           WHERE c.status NOT IN {CLOSED}
           GROUP BY 1 ORDER BY 2 DESC, 1"""),
]


def _norm(value):
    """Values as an answer would be judged: numbers to one decimal place, text and dates as text."""
    if isinstance(value, bool):
        return str(value).lower()
    if isinstance(value, str) and value.strip().lower() in ("yes", "no", "y", "n"):
        return "true" if value.strip().lower() in ("yes", "y") else "false"
    if isinstance(value, (int, float)) or type(value).__name__ == "Decimal":
        return f"{float(value):.1f}"
    return str(value).strip().lower()


def _values(row):
    """A row's values as an answer would be judged. A month written 'YYYY-MM', or a date, also counts as its
    year and month, so '2026-10', (2026, 10) and 2026-10-01 all name October 2026."""
    values = []
    for value in row:
        if value is None:
            continue
        if isinstance(value, str) and re.fullmatch(r"\d{4}-\d{2}", value.strip()):
            values += [_norm(int(value[:4])), _norm(int(value[5:7]))]
        elif isinstance(value, (date, datetime)):
            values += [_norm(value.isoformat()), _norm(value.year), _norm(value.month)]
        else:
            values.append(_norm(value))
    return values


def matches(expected_rows, actual_rows):
    """True if every expected row turns up in some actual row (any column order, extra columns allowed).

    Empty values in the expected rows are skipped: "no previous month" may come back as NULL, 0 or nothing.
    """
    actual = [_values(row) for row in actual_rows]
    for row in expected_rows:
        needed = _values(row)
        if not any(all(needed.count(v) <= candidate.count(v) for v in set(needed)) for candidate in actual):
            return False
    return True
