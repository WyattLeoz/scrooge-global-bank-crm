-- Every live client has an NRIC/FIN. V33 added the columns nullable and the API has required one on every
-- new client since; clients from before V33 got theirs on their next edit (and demo clients from the seed).
-- A soft-deleted client may still have none.
--
-- Run only once no live client is missing one. A CHECK applies to every later update of a row, so a live
-- client without an NRIC/FIN would make even a handover or a verification update fail. The count below
-- stops the migration with a clear message instead, and the whole file rolls back with it: list them as an
-- Admin under Clients (NRIC/FIN "Not recorded"), have their Agents record one or delete them, then deploy
-- again. The message carries only a count.
--
-- Compatible with the previous release: it never clears an NRIC/FIN and creates clients only with one, so
-- once every live client has one it cannot write a row this check refuses. The client table is small, so
-- validating while ADD CONSTRAINT holds its lock is brief.

DO $$
DECLARE
    missing BIGINT;
BEGIN
    SELECT count(*) INTO missing FROM client WHERE lifecycle <> 'DELETED' AND nric_hmac IS NULL;
    IF missing > 0 THEN
        RAISE EXCEPTION 'V39: % live client(s) have no NRIC/FIN. Record one for each, or delete them, then deploy again.', missing;
    END IF;
END $$;

ALTER TABLE client
    ADD CONSTRAINT ck_client_live_nric CHECK (lifecycle = 'DELETED' OR nric_hmac IS NOT NULL);
