"""Is every number in an answer backed by a query result?

The lake agent runs this on its own answer before an Admin sees it, and the eval grades with it, so both
hold the agent to one rule: a number an Admin reads can be found in "How it got this".
"""
import re
from decimal import Decimal

NUMBER = re.compile(r"(?<![\w.])-?\d[\d,]*(?:\.\d+)?")


def ungrounded_numbers(text, results, given=""):
    """Numbers in the answer that nothing supports, at the precision the answer gives them.

    Supported: a value a query returned (or that value as a percentage), a number inside a text value it
    returned (the age band "20-29"), a column total, a row's total or two of its numbers added, a result's
    row count, zero, or a number in `given` (the question, the agent's SQL and its rules). Years, dates, times, tokens and case numbers are removed first. A difference is not
    supported: "the other 6" should come from a query.
    """
    # Models write dates and ranges with typographic dashes too (2026‑10‑28 with U+2011): read them as "-".
    text = re.sub(r"[‐-―−]", "-", text)
    cleaned = re.sub(r"\b(client|agent|account|case|transaction)_[0-9a-f]{16}\b|CASE-\d{4}-\d+|\b\d{4}-\d{2}(-\d{2})?\b|"
                     r"\b\d{1,2}:\d{2}(:\d{2})?\b|\b(19|20)\d{2}\b|\b\d{1,2} (Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)\w*|"
                     r"\b(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)\w* \d{1,2}\b(-\d{1,2}\b)?",  # and a range: Jul 25-31
                     " ", text)
    values = [0.0]
    for rows in results:
        values.append(float(len(rows)))
        columns = {}
        for row in rows:
            numbers = []
            for index, value in enumerate(row):
                if isinstance(value, bool) or value is None:
                    continue
                if isinstance(value, str):
                    values += [float(n.replace(",", "")) for n in NUMBER.findall(value)]
                    continue
                if isinstance(value, (int, float, Decimal)):
                    values.append(float(value))
                    numbers.append(float(value))
                    columns.setdefault(index, []).append(float(value))
            # "12 cases: 4 open, 8 closed": two numbers in one row, added, as a column total is.
            values += [sum(numbers)] + [a + b for i, a in enumerate(numbers) for b in numbers[i + 1:]]
        values += [sum(column) for column in columns.values()]
    values += [float(n.replace(",", "")) for n in NUMBER.findall(given)]
    missing = []
    for raw in NUMBER.findall(cleaned):
        number = float(raw.replace(",", ""))
        places = len(raw.split(".")[1]) if "." in raw else 0
        # Within half a unit of the last digit shown, plus float slack: 5058.125 supports "5,058.13".
        tolerance = 0.5 * 10 ** -places + 1e-9
        if not any(abs(v - number) <= tolerance or abs(v * 100 - number) <= tolerance for v in values):
            missing.append(raw)
    return missing
