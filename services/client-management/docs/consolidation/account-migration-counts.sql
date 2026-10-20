-- Phase 0 compatibility baseline: Account Management source inventory queries.
--
-- These read-only queries are the migration rehearsal's count, identifier, and aggregate
-- digest evidence for the Account data cutover (implementation plan Task 6.1). They are
-- recorded at Phase 0 and executed against the Account Management source snapshot later.
-- Run them with a read-only credential against schema `account_management`.
--
-- Guarantees:
--   * Queries return aggregate counts/digests and bounded summary dimensions only. No account
--     or client identifier, timestamp, or free-form payload is returned as a value.
--   * Every digest normalizes TIMESTAMPTZ values to UTC with a fixed format
--     (`YYYY-MM-DD"T"HH24:MI:SS.US"Z"`) so the digest does not vary with the PostgreSQL
--     session timezone. The rehearsal must additionally pin `SET TIME ZONE 'UTC'`.
--   * Digest rows use canonical JSON arrays rather than delimiter concatenation, so values
--     containing delimiters or newlines cannot produce the same encoded row stream.
--
-- Set the session timezone explicitly before running:
--   SET TIME ZONE 'UTC';

-- 1. Total and active/deleted account counts.
SELECT
    count(*)                                                   AS total_accounts,
    count(*) FILTER (WHERE deleted_at IS NULL)                 AS active_accounts,
    count(*) FILTER (WHERE deleted_at IS NOT NULL)             AS deleted_accounts,
    count(DISTINCT client_id)                                  AS distinct_clients
FROM bank_account;

-- 2. Per-lifecycle and currency breakdown.
SELECT currency, (deleted_at IS NULL) AS is_active, count(*) AS row_count
FROM bank_account
GROUP BY currency, (deleted_at IS NULL)
ORDER BY currency, is_active;

-- 3. Deterministic aggregate digest over immutable account content.
--    Ordered by account_id so the digest is stable across runs and snapshots. All
--    timestamps are normalized to UTC with a fixed microsecond format.
SELECT
    md5(string_agg(
        jsonb_build_array(
            account_id::text,
            client_id::text,
            account_type,
            account_status,
            to_char(opening_date, 'YYYY-MM-DD'),
            initial_deposit::text,
            currency,
            branch_id,
            to_char(created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
            to_char(deleted_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
            record_version::text
        )::text,
        E'\n' ORDER BY account_id::text
    ))                                                         AS account_content_digest
FROM bank_account;

-- 4. Optimistic-lock and soft-deletion anomaly count (no identifiers returned).
SELECT count(*) AS anomalous_account_rows
FROM bank_account
WHERE record_version < 0
   OR (deleted_at IS NOT NULL AND deleted_at < created_at);

-- 5. Undelivered outbox state that must be drained before cutover, with content digests
--    so the migration can prove it preserved pending delivery intent and content.
SELECT
    'audit_outbox' AS outbox,
    delivery_status,
    count(*) AS row_count,
    coalesce(sum(attempts), 0) AS total_attempts,
    md5(string_agg(
        jsonb_build_array(
            event_id::text,
            operation_id,
            correlation_id,
            actor_id,
            client_id::text,
            account_id::text,
            action,
            outcome,
            to_char(occurred_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
            to_char(delivered_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
            delivery_status,
            to_char(next_attempt_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
            last_error_category,
            to_char(failed_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
            redrive_count::text
        )::text,
        E'\n' ORDER BY event_id::text
    )) AS content_digest
FROM audit_outbox
GROUP BY delivery_status
UNION ALL
SELECT
    'reservation_commit_outbox' AS outbox,
    CASE WHEN completed_at IS NULL THEN 'PENDING' ELSE 'COMPLETED' END AS delivery_status,
    count(*) AS row_count,
    coalesce(sum(attempts), 0) AS total_attempts,
    md5(string_agg(
        jsonb_build_array(
            command_id::text,
            reservation_id::text,
            correlation_id,
            to_char(created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
            to_char(completed_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
            attempts::text
        )::text,
        E'\n' ORDER BY command_id::text
    )) AS content_digest
FROM reservation_commit_outbox
GROUP BY (completed_at IS NULL)
ORDER BY outbox, delivery_status;

-- 6. Outstanding reservation-commit commands (must be empty after drain).
SELECT count(*) AS pending_reservation_commits
FROM reservation_commit_outbox
WHERE completed_at IS NULL;
