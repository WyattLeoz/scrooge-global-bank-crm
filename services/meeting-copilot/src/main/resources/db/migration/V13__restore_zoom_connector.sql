-- Zoom is a connector again: the team decided Gmail and Calendar alone do not carry what was said in a client
-- meeting, so the copilot reads the transcripts of recorded Zoom meetings the client attended (docs/features/
-- feature-05-meeting-context-copilot.md, "Zoom restored").
--
-- V12 took 'ZOOM' out of the provider constraints and deleted every stored Zoom connection; it is never edited
-- (Flyway checksums applied migrations), so this puts the value back with a new migration. The constraints keep
-- their names. Nothing is inserted: an Agent connects Zoom again through the normal OAuth flow, and the refresh
-- tokens V12 deleted are not recoverable.
--
-- context_item.source_kind (V1) never lost 'ZOOM_MEETING_NOTE', so it needs no change here.
--
-- Version note: like V12, V13 is outside the ranges in docs/features/feature-05-worktree-plan.md and is taken
-- with Kz's approval of the plan that introduced it.

ALTER TABLE connector_credential DROP CONSTRAINT ck_connector_credential_provider;
ALTER TABLE connector_credential
    ADD CONSTRAINT ck_connector_credential_provider CHECK (provider IN ('GMAIL', 'GOOGLE_CALENDAR', 'ZOOM'));

ALTER TABLE connector_oauth_state DROP CONSTRAINT ck_connector_oauth_state_provider;
ALTER TABLE connector_oauth_state
    ADD CONSTRAINT ck_connector_oauth_state_provider CHECK (provider IN ('GMAIL', 'GOOGLE_CALENDAR', 'ZOOM'));
