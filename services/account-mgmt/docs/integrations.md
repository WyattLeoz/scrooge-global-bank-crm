# Integration contracts

## User Management current-session authorization

Every protected Account request calls `POST /internal/v1/authorization-checks` using the Account service's client-credentials token with scope `user-management/authorization.check`. The request contains only validated token claims (`sub`, `origin_jti`, `auth_time`) plus Account's endpoint classification and the `X-CRM-User-Initiated` signal. The human bearer token is never forwarded. A negative decision fails closed; a timeout, machine-authentication failure, or malformed response maps to `503`.

## Client Management coordination

Account calls Client Management using its client-credentials token with scope `client-management/internal.access`. It supplies the authoritative CRM user UUID returned by User Management as `requestingActorId`; caller-supplied actor identity or role is never trusted.

Creation uses the implemented protocol:

1. `POST /internal/v1/client-eligibility-checks`.
2. `POST /internal/v1/client-lifecycle-reservations` with the Account request's idempotency key.
3. Persist the account, audit event, and reservation-commit outbox command in one local transaction.
4. The durable dispatcher calls `POST /internal/v1/client-lifecycle-reservations/{id}/commit` after local commit and retries failures.
5. If local persistence fails, Account best-effort calls `POST /internal/v1/client-lifecycle-reservations/{id}/release` with `ACCOUNT_CREATION_FAILED`.

Reads and deletion call `POST /internal/v1/client-access-decisions` with `{clientId, requestingActorId, legalEntityId, action}`. Allowed actions are `READ_ACCOUNTS` and `DELETE_ACCOUNT`. Denials are exposed as the same unavailable-resource response as absence, so ownership, entity, and lifecycle details cannot be probed.

For its deletion guard, Client Management calls `GET /internal/v1/client-account-summaries/{clientId}` using its client-credentials token with `account-management/internal.access` and `X-Legal-Entity-ID`. Account validates the configured Client Management machine `client_id`, deployment legal entity, and scope, then returns `{clientId, activeAccountCount}`. Only accounts whose `deleted_at` is null are counted. The endpoint returns no account or client PII, and dependency failure keeps Client deletion fail-closed.

Reservation expiry ends the temporary deletion lock but does not invalidate a later trusted confirmation. Client accepts `ACQUIRED → COMMITTED`, `EXPIRED → COMMITTED`, and idempotent `COMMITTED → COMMITTED`; an explicitly `RELEASED` reservation remains a conflict.

## Transaction references

`GET /internal/v1/accounts/{accountId}/transaction-reference` is expected to return `{ "hasReferences": true|false }`; timeout or unavailability aborts deletion. No Transaction Management provider or machine scope exists in this checkout. The existing adapter still forwards the human token solely for this unresolved dependency. It must not be considered production-ready, and must be replaced with a client-credentials contract before deployment. Account Management never reads or changes Transaction tables.

## Audit

The database transaction inserts the account operation and its outbox event together. The dispatcher posts to `/internal/v1/audit-events` with event ID as idempotency key. The shared sink must deduplicate, encrypt, deny update/delete to service principals, and apply retention/object-lock controls. Failed delivery stays pending and is retried; operational logs and audit events remain separate. Outbox payloads contain identifiers and operational metadata, never tokens or client PII.
