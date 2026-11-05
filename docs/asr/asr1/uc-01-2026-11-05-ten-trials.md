# UC-01: ten deployed revocation trials

**PASS: 10/10 trials and 40/40 endpoint checks.** Maximum observed refusal time was **2625.60 ms (2.6256 seconds)**, below the 5,000 ms target.

Ran on **5 November 2026**, with trial start times from **21:35:14 to 21:37:05 Singapore time**, against https://d111111abcdef8.cloudfront.net. These are ten new trials, separate from the [earlier single trial](uc-01-2026-11-05.md).

## Method

Reused the same existing synthetic Agent and Admin; no users were created. Each trial obtained fresh Cognito access tokens, confirmed the Agent's identity and active status, and checked HTTP 200 on all four protected endpoints before sending the CRM disable request. Every disable returned 202. Each unchanged Agent token was then replayed, and all four endpoints returned JSON HTTP 401 while that token was still unexpired.

A monotonic timer starts immediately before sending the disable request and stops when each denial response completes. This includes disable processing, network latency and preceding probes, because probes execute sequentially. Results are conservative client-observed bounds rather than isolated service processing times.

## Results

All values below are milliseconds from sending the disable request. Trial numbers link to individual sanitized JSON records.

| Trial | User Management | Client Management | Smart Case Desk | Engagement & Outreach | Result |
| --- | --- | --- | --- | --- | --- |
| [01](uc-01-2026-11-05-trial-01.json) | 1218.81 | 1642.07 | 2066.73 | 2625.60 | PASS |
| [02](uc-01-2026-11-05-trial-02.json) | 260.61 | 350.64 | 565.62 | 661.16 | PASS |
| [03](uc-01-2026-11-05-trial-03.json) | 243.59 | 393.69 | 540.51 | 677.76 | PASS |
| [04](uc-01-2026-11-05-trial-04.json) | 552.67 | 812.07 | 963.22 | 1090.69 | PASS |
| [05](uc-01-2026-11-05-trial-05.json) | 931.36 | 1233.74 | 1588.44 | 1923.20 | PASS |
| [06](uc-01-2026-11-05-trial-06.json) | 211.63 | 309.10 | 403.97 | 532.91 | PASS |
| [07](uc-01-2026-11-05-trial-07.json) | 206.33 | 324.30 | 461.43 | 546.20 | PASS |
| [08](uc-01-2026-11-05-trial-08.json) | 488.76 | 831.81 | 1015.08 | 1165.50 | PASS |
| [09](uc-01-2026-11-05-trial-09.json) | 230.32 | 343.41 | 443.27 | 543.67 | PASS |
| [10](uc-01-2026-11-05-trial-10.json) | 214.31 | 333.37 | 421.48 | 500.26 | PASS |

Endpoints, in table order:

- User Management: GET /api/v1/me
- Client Management: GET /api/v1/clients?page=0&size=1
- Smart Case Desk: GET /api/v1/cases?page=0&size=1
- Engagement & Outreach: GET /api/v1/outreach/me

[Combined raw evidence](uc-01-2026-11-05-ten-trials.json) contains all ten trials, exact timestamps and cleanup checks. See the [test procedure](../../services/user-management/testing.md#uc-01-timed-deployed-access-revocation).

## Cleanup and scope

After every trial, observed the Agent disabled in Cognito, re-enabled them through the CRM, confirmed Cognito enabled and CRM ACTIVE, and verified a fresh sign-in returned 200 from /api/v1/me. The old token continued to return 401 after re-enabling. The Agent was left active after trial 10.

MFA was OFF throughout, as configured by the operator. There was one Agent session per trial, with ten successive sign-ins for the same account. This does not test simultaneous sessions, every protected route, the Lake agent, database transaction atomicity, or the exact completion time of Cognito global sign-out. The deployed revision was not independently established; individual records distinguish the local checkout revision from deployed provenance. No Terraform applies or infrastructure changes were performed for this test.

Suggested Security view result:

> Verified on deployed dev on 5 November 2026 across ten trials: after an Admin disabled the same synthetic test Agent, replaying each trial's unexpired token returned 401 from User Management, Client Management, Smart Case Desk and Engagement & Outreach. All 40 tested endpoint checks passed; the slowest refusal was 2.626 seconds from sending the disable request (target <=5 seconds). The Agent was re-enabled after each trial, and old tokens remained refused.
