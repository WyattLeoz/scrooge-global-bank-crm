# User Management setup

Use Java 25, Maven 3.9+, Docker, Bash and the intended authenticated AWS profile. Copy the service's `.env.example` to `.env` and configure it before startup.

If also running the case service, avoid its PostgreSQL port 5433: choose another `DB_HOST_PORT` in User Management's `.env` (for example 55431) and use that same port in `DB_URL`, retaining the configured database name.

For a fresh local database, bootstrap the Root once from the repository root:

```bash
bash services/user-management/start-local.sh --bootstrap-root
```

This requires `ROOT_BOOTSTRAP_EMAIL_SECRET_ID` in `.env`. Bootstrap exits after recording the initial Root; then run the normal launcher to start the API and identity delivery:

```bash
bash services/user-management/start-local.sh
```

The launcher starts PostgreSQL and keeps the service in the foreground. Use the invitation sent to the configured Root email to complete account setup.

## Shared-dev connection-pool experiment

The dev Terraform configuration sets User Management's minimum and maximum Hikari pool size to 20 per task to test authorization behaviour during sudden load. Both `DB_POOL_MAX`/`DB_POOL_MIN` and the higher-precedence `SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE`/`SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE` are overridden. Other core services retain their five-connection maximum. The pool-acquisition timeout remains three seconds and Client Management's authorization timeout remains 250 ms.

Keeping the pool fully warm preserves the existing startup policy and avoids opening the extra connections during the measured burst. Two tasks can hold 40 User Management connections; at the configured ten-task scaling maximum, the budget is 200, in addition to other services and workers. Review Aurora's total connection budget before deployment. This is an experiment, not a confirmed fix: after an approved deployment, compare the same burst workload, authorization failures and database load. Roll back this experiment to restore the five-connection warm pool if it does not help. Local Terraform checks do not establish deployed performance.

## Slow authorization checks

Client Management and the other consuming services give an internal authorization check 250 ms. User Management logs one line for each check that takes 100 ms or more (`crm.authorization-check.slow-log-threshold`, env `CRM_AUTHORIZATION_CHECK_SLOW_LOG_THRESHOLD`; `0ms` logs every check), so a burst that trips the callers' circuit breakers shows where the time went:

```text
Slow authorization check: totalMs=212 beforeAndAfterMs=31 transactionMs=144 bodyMs=37 firstReadMs=4 lockWaitMs=2 establishMs=29 path=ESTABLISHED status=200 poolActiveAtStart=20 poolWaitingAtStart=14 poolActive=20 poolWaiting=9 poolTotal=20 uptimeS=1204
```

| Field | Meaning |
| --- | --- |
| `totalMs` | The whole request inside User Management, from the first filter to the written response |
| `beforeAndAfterMs` | Outside the transaction: token validation, reading the request, writing the response |
| `transactionMs` | Taking a pooled connection, beginning the transaction and committing it. High with `poolWaitingAtStart` above 0 means requests queued for a connection |
| `bodyMs` | The check itself; `firstReadMs`, `lockWaitMs` (taking the user-row lock) and `establishMs` (creating the session and login record) are parts of it |
| `path` | `EXISTING` session (one read), `ESTABLISHED` by this check, `JOINED` (another first request created it), `REFUSED` (no session created), `NONE` (refused before the controller, e.g. a bad machine token) |
| `pool*` | The Hikari pool at the start and end of the request: connections in use, requests waiting for one, connections open |
| `uptimeS` | Seconds since the JVM started: a cold task is in its first minutes |

The line holds no subject, token or user id. Find the lines in CloudWatch Logs Insights on `/ecs/scrooge-crm-dev/user-management` with `filter @message like /Slow authorization check/`. The `crm.authorization.check` timer records the same check in memory but is not exported, so this log is the deployed evidence.

## Startup warm-up

A just-started User Management answers its first requests slowly while the web, security and persistence layers set themselves up, and a burst arriving first waits for that together. Measured locally with `AuthorizationBurstIT`, 105 simultaneous first sign-ins on a cold service all took over 250 ms (maximum 594 ms); with the warm-up, none did (maximum about 165 ms). Client Management reaches this service through Cloud Map, which has no health check, so the warm-up runs around the port opening rather than relying on readiness:

1. **Before the port opens** (`AuthorizationCheckWarmUp`): about 3,000 checks for a subject no user has, which read and are refused without writing; three complete first sign-ins inside transactions that are rolled back (`FirstSignInRehearsal`), so no user, session or login record is kept; the JSON, validation and token-signature steps on throwaway values; and one fetch of Cognito's signing keys.
2. **Just after it opens, before the service reports ready** (`RefusedRequestWarmUp`): 20 requests to itself with no valid token, each refused with 401.

Startup takes about two to three seconds longer locally, more on a 0.5 vCPU task; it stops after 30 s regardless. Each step logs `Authorization check warm-up: …`, and a failure there is logged and never stops startup. Set `CRM_AUTHORIZATION_CHECK_WARM_UP=false` to turn it off.
