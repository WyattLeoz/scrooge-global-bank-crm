# Integration contracts

## Client authorization decision

`POST /internal/v1/client-authorization-decisions` receives the original user access token (never an agent ID/role from the body), correlation ID, `{clientId, action, legalEntityId}`. The Client Service independently validates the token and returns 204 only if the client exists, is lifecycle-eligible, belongs to that legal entity, the user is enabled with current roles, and the actor owns/has the requested permission. It returns the same 404 for absent/inaccessible/cross-entity clients and 409 for lifecycle conflict. No identity-verification prerequisite is requested. Timeout is 500 ms connect/1.5 s read, no authorization cache, no retry of mutating Account requests inside this service; clients retry safely with `Idempotency-Key`.

To close the validation/insertion race, Client Management must add an agreed opening reservation: reserve → insert account → confirm, with reservation expiry and reconciliation. Until available, creation is fail-closed but not cross-service atomic; this limitation is explicit.

## Transaction references

`GET /internal/v1/accounts/{accountId}/transaction-reference` returns `{ "hasReferences": true|false }`. Timeout/unavailability aborts deletion. Account Management never reads or changes Transaction tables. Transaction Management must add Account ID to its association contract before it can implement this reliably; Client ID cannot identify an account.

## Audit

The database transaction inserts the account operation and its outbox event together. The dispatcher posts to `/internal/v1/audit-events` with event ID as idempotency key. The shared sink must deduplicate, encrypt, deny update/delete to service principals, and apply retention/object-lock controls. Failed delivery stays pending and is retried; operational logs and audit events remain separate. Outbox includes actor subject, client ID, optional account ID, action, UTC occurrence, outcome, operation/correlation/event IDs and no token or PII. The account ID is absent only for client-level account-list reads that do not affect one account.
