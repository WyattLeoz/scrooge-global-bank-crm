# ASR 1: Immediate Staff Access Revocation

**Use case:** UC-01 (Security view; Feature 1).

When an Admin disables a staff member, User Management ends their CRM sessions and queues Cognito global sign-out. Protected services check current access on every request. The target is to refuse the disabled user's next request within **5 seconds**, even with an unexpired token.

## Verified result

On deployed dev on **5 November 2026**, all **10 trials and 40 endpoint checks passed**. User Management, Client Management, Smart Case Desk and Engagement & Outreach returned HTTP 401 when the disabled Agent's unchanged, unexpired token was replayed. The slowest observed refusal was **2.626 seconds**, timed from sending the disable request.

One existing synthetic Agent and one Admin were reused. After every trial, the Agent was re-enabled, fresh sign-in succeeded and the old token remained rejected. No new users were created.

## Evidence

- [Ten-trial report](uc-01-2026-11-05-ten-trials.md): method, per-trial timings, cleanup, limits and suggested wording for the Security view.
- [Combined data](uc-01-2026-11-05-ten-trials.json): all ten sanitized trial records. Individual records are named `uc-01-2026-11-05-trial-01.json` through `uc-01-2026-11-05-trial-10.json` and linked from the report.
- [Initial single-trial report](uc-01-2026-11-05.md) and [data](uc-01-2026-11-05.json): retained separately from the ten-trial run.
- [Test procedure](../../services/user-management/testing.md#uc-01-timed-deployed-access-revocation) and [test script](../../../services/user-management/tests/revocation_acceptance.py).

## Scope

Each trial used one Agent session and the same four protected endpoints. MFA was disabled during the run. These results do not establish simultaneous-session coverage, every protected route, the Lake agent, database transaction atomicity or the exact completion time of Cognito global sign-out. Timings include network and disable latency; sequential probes give conservative observed bounds. The deployed revision was not independently established.
