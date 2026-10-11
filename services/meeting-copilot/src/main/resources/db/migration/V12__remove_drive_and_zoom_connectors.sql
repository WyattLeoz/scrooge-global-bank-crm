-- Gmail and Google Calendar are the only connectors now: Zoom and Google Drive were removed from the service.
--
-- Version note: V12 is outside the ranges in docs/features/feature-05-worktree-plan.md; it was taken with Kz's
-- approval of the plan that introduced it.
--
-- This deletes what a removed provider left behind. It does NOT revoke anything at the provider: revoking needs
-- an HTTP call and the credential-encryption key, neither of which belongs in a startup migration. Revocation is
-- done by hand instead - remove the app's access in the Google Account (Third-party access) and delete the Zoom
-- app - see docs/features/feature-05-build-plan.md, Phase 21.

-- Hard delete, deliberately: AGENTS.md says "soft delete everywhere", and this is the break (rule 7). A refresh
-- token for a provider this service can no longer use or revoke has no purpose left, so keeping the encrypted
-- token (as a soft delete would) is only risk. Nothing is read, decrypted or logged here. The history of
-- connecting and disconnecting stays in copilot_event, which is not touched.
DELETE FROM connector_oauth_state WHERE provider IN ('GOOGLE_DRIVE', 'ZOOM');
DELETE FROM connector_credential WHERE provider IN ('GOOGLE_DRIVE', 'ZOOM');

-- With the rows gone the two values can leave the constraints, so a removed provider can never be stored again.
ALTER TABLE connector_credential DROP CONSTRAINT ck_connector_credential_provider;
ALTER TABLE connector_credential
    ADD CONSTRAINT ck_connector_credential_provider CHECK (provider IN ('GMAIL', 'GOOGLE_CALENDAR'));

ALTER TABLE connector_oauth_state DROP CONSTRAINT ck_connector_oauth_state_provider;
ALTER TABLE connector_oauth_state
    ADD CONSTRAINT ck_connector_oauth_state_provider CHECK (provider IN ('GMAIL', 'GOOGLE_CALENDAR'));

-- Deliberately NOT changed: context_item.source_kind (V1) still allows 'ZOOM_MEETING_NOTE', and
-- source_reference.source_kind is unconstrained text. Rows gathered while Zoom existed are kept as history and
-- must stay readable; the value is kept (as retired) in the SourceKind enum for the same reason.
