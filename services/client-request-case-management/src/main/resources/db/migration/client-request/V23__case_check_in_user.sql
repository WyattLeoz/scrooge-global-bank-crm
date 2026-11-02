-- Expand: who checks in with the client after a completed case, when the client has since moved to another agent. A
-- handover fills it for cases completed in the check-in window; null means the agent the case is assigned to. The case
-- itself stays with the agent who completed it. Nullable, and the previous release neither maps nor writes it.
ALTER TABLE request_case ADD COLUMN check_in_user_id UUID;
