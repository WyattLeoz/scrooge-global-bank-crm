-- Expand: when the case's client was erased (Client Management's client.erased event) and the client's personal data on
-- the case and everything under it was blanked. The case row stays, with its ids, statuses and times, so counts and the
-- audit trail still resolve. A reader result or other late write for an erased case is ignored. Nullable and without a
-- default, so adding it rewrites no rows; the previous release neither maps nor writes it and reads an erased case like
-- any other, with the placeholders the erasure left.
ALTER TABLE request_case ADD COLUMN client_erased_at TIMESTAMPTZ;
