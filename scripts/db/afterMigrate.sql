-- Runtime roles must never modify the migration history.
DO $$
DECLARE app_role text := current_database() || '_app';
BEGIN
  IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = app_role) THEN
    EXECUTE format('REVOKE ALL ON TABLE %I.flyway_schema_history FROM %I', current_schema(), app_role);
  END IF;
END $$;
