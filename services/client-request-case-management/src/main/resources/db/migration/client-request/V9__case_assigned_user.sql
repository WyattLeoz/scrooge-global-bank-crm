-- Expand: the assigned agent's User Management user id, beside their Cognito subject.
-- Nullable so the previous release, which writes only assigned_agent_id, keeps working.
-- Filled for new cases by the application, for an agent's older cases when they next use
-- the service, and for every case by the deploy's seed task (User Management is another
-- database, so this migration cannot). A later release reads it and drops the subject.
ALTER TABLE request_case ADD COLUMN assigned_user_id UUID;
