-- One-time local recovery for the pre-main branch's V11/V12 promotion migrations.
-- Run only against the identified local User Management database, with its service stopped.
-- Preserve application data and the original promotion checksums/installation timestamps.
BEGIN;
SET LOCAL search_path TO user_management;
LOCK TABLE flyway_schema_history IN EXCLUSIVE MODE;
DO $$
BEGIN
    IF (SELECT count(*) FROM flyway_schema_history WHERE version IS NOT NULL) <> 12
       OR EXISTS (SELECT 1 FROM flyway_schema_history WHERE NOT success)
       OR NOT EXISTS (SELECT 1 FROM flyway_schema_history
           WHERE version = '11' AND checksum = 1681846189 AND success
             AND script = 'V11__add_promotion_operation_intents.sql'
             AND description = 'add promotion operation intents')
       OR NOT EXISTS (SELECT 1 FROM flyway_schema_history
           WHERE version = '12' AND checksum = 2092009356 AND success
             AND script = 'V12__reserve_promotion_client_transfers.sql'
             AND description = 'reserve promotion client transfers')
       OR EXISTS (SELECT 1 FROM flyway_schema_history WHERE version = '13') THEN
        RAISE EXCEPTION 'Recovery refused: history does not match the known local pre-main promotion migrations';
    END IF;
END
$$;

UPDATE flyway_schema_history
SET version = CASE version WHEN '11' THEN '12' ELSE '13' END,
    script = CASE version WHEN '11' THEN 'V12__add_promotion_operation_intents.sql'
                         ELSE 'V13__reserve_promotion_client_transfers.sql' END
WHERE version IN ('11', '12');

-- Execute main's missing V11, rather than marking its checksum as applied without its SQL.
DROP INDEX IF EXISTS uq_crm_user_single_root;
INSERT INTO flyway_schema_history
    (installed_rank, version, description, type, script, checksum, installed_by, execution_time, success)
SELECT coalesce(max(installed_rank), 0) + 1, '11', 'allow multiple root admins', 'SQL',
       'V11__allow_multiple_root_admins.sql', -2085511274, current_user, 0, true
FROM flyway_schema_history;
COMMIT;
