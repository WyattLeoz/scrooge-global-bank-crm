-- A deadline on each case: when the client is owed an answer, set from its category when it opens (see CaseDeadlines).
-- Additive and nullable. The previous release neither reads nor writes it; a case it opens during a rollout has no
-- deadline until an agent changes its category or due date.
ALTER TABLE request_case ADD COLUMN due_at TIMESTAMPTZ;

-- Existing cases get the deadline their category gives: that many weekdays (in Singapore) after opening, at the same
-- time of day. Disputes 3, personal details changes 5, anything else 2.
UPDATE request_case rc SET due_at = (
    SELECT rc.created_at + make_interval(days => n)
    FROM generate_series(1, 30) AS n
    WHERE extract(isodow FROM (rc.created_at + make_interval(days => n)) AT TIME ZONE 'Asia/Singapore') < 6
    ORDER BY n
    OFFSET (CASE rc.category WHEN 'TRANSACTION_DISPUTE' THEN 3 WHEN 'PERSONAL_DETAILS_CHANGE' THEN 5 ELSE 2 END) - 1
    LIMIT 1);

-- Finding an agent's open cases that are due soon or overdue.
CREATE INDEX ix_request_case_open_due ON request_case (assigned_user_id, due_at)
    WHERE status NOT IN ('REJECTED', 'COMPLETED');
