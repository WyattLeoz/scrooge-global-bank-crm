# User Management testing

With Java 25 and Docker available, from `services/user-management/`, run `mvn test` for unit/slice checks and `mvn verify` for the integration suite with Docker. Tests using fake identity-provider or audit boundaries must be reported as such.

## UC-01: timed deployed access revocation

Use one existing, active **test Agent** and a separate Admin allowed to disable that Agent. No new users or AWS SDK dependencies are needed. This test **disables the Agent and ends their sessions**. Re-enable them from Team after collecting evidence, then sign in again. Do not use a staff account needed by someone else during the test.

Sign in to deployed dev in separate browser profiles for the Admin and Agent (including MFA). Privately copy each Cognito **access token** from its browser's authenticated API request Authorization header; omit the `Bearer ` prefix. Keep both sessions open. The script prompts for tokens with input hidden; do not put tokens in commands, reports or screenshots.

From the repository root with Python 3, run:

```powershell
.\.venv\Scripts\python.exe services/user-management/tests/revocation_acceptance.py --base-url https://YOUR-DISTRIBUTION.cloudfront.net --output revocation-result.json
```

The command uses the repository's existing Windows virtual environment; otherwise use your Python 3 executable. The default probe is `GET /api/v1/me`. To cover other services, repeat `--probe /api/v1/ACTUAL-PROTECTED-PATH` for Agent-accessible GET endpoints. Each must return 200 before disable. Use the same existing Agent for every probe; no extra dummy users are required. The report covers only the listed paths and one signed-in session.

The script verifies the target is an active Agent, checks token expiry and baseline access, sends the CRM disable request with an idempotency key, then replays the unchanged Agent token. Timing uses a monotonic clock starting **before** the disable request and ending when each denial response completes, including client/network/disable latency. Pending paths are polled in order with a 250 ms pause between rounds; requests time out after 5 seconds. Slow earlier probes can delay later observations, so this is a conservative observed bound. A JSON 401/403 received within 5 seconds while the token is unexpired passes; redirects, 503s, network failures and other errors never pass. The observation loop stops after approximately 10 seconds, plus any in-flight request time.

Exit codes: 0 = all selected probes passed; 1 = timing/denial assertion failed; 2 = preflight or execution error (no completed acceptance result). The optional output file must not already exist. It contains sanitized timestamps, paths, HTTP statuses and timings, never tokens or response bodies. Inspect the evidence and record the deployed revision alongside it before adding a result to the Security view. Repeat with fresh sign-ins for additional trials and report the maximum time. Re-enable the Agent between trials.

This checks deployed denial timing; it does not independently establish database transaction atomicity, Cognito outbox completion, multiple-session coverage or endpoints that were not probed. A local mock run is script validation only, not evidence that deployed UC-01 passed.

Latest live result: [5 November 2026 — ten trials, all 40 endpoint checks passed; maximum 2.626 seconds](../../asr/asr1/uc-01-2026-11-05-ten-trials.md), with scope, cleanup and raw evidence. The [earlier single-trial result](../../asr/asr1/uc-01-2026-11-05.md) is retained separately.

## Authorization burst (local measurement)

`AuthorizationBurstIT` sends 105 simultaneous first sign-ins to the internal authorization check over real HTTP, with one signed machine token and a PostgreSQL container: first on a cold JVM, then after a warm-up on other users, then again on the now-existing sessions. It prints each caller's latency against Client Management's 250 ms budget and User Management's own breakdown from the [slow-check log](setup.md#slow-authorization-checks). It is opt-in and asserts only that every check answered 200:

```bash
mvn verify -Dtest=NONE -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=AuthorizationBurstIT -Dburst=true
```

`-Dburst.users` and `-Dburst.warm-seconds` change the burst size and the test's own warm-up length. `-Dburst.warm-up=true` turns on the [startup warm-up](setup.md#startup-warm-up) so the first burst shows its effect (use it with `-Dburst.warm-seconds=0`); `-Dburst.prime=N` and `-Dburst.prime-refused=N` send N real first sign-ins, or N token-refused requests, before the first burst. The database is local, not Aurora, and the CPU is the machine's, not a 0.5 vCPU task, so the results show where time goes, not deployed latency.

`AuthorizationServeIT` (`-Dserve=true -Dserve.dir=<dir>`) instead keeps User Management serving on port 18081 with seeded users, for Client Management's [burst through User Management](../client-management/testing.md#authorization-burst-through-user-management).
