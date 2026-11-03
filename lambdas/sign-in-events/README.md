# Sign-in events

Python 3.13 Lambda behind a CloudWatch Logs subscription filter on the Cognito user-activity log group. It decodes the gzip + base64 payload, keeps only `SignIn` events whose `eventResponse` is `Fail`, and sends one SQS message per event to `QUEUE_URL`:

```json
{"eventId": "...", "userName": "<CRM user id>", "creationDate": "2026-11-02T01:23:45.000Z",
 "eventResponse": "Fail", "challenges": [{"challengeName": "Password", "challengeResponse": "Failure"}],
 "riskDecision": "PASS"}
```

`creationDate` is converted to ISO-8601 UTC (Cognito writes it as `Wed Jul 17 17:25:55 UTC 2024`; the record's `eventTimestamp` is the fallback). IP address, device, location, user sub and client ID are dropped; they stay only in the log group. A failed send raises, so Lambda retries the invocation (twice, within an hour); a batch that still fails goes to the `sign-in-events-failed` queue, Lambda's on-failure destination ([operations](../../docs/cloud/operations.md#failed-sign-ins)). User Management deduplicates on `eventId`, so a replayed batch records each event once.

Handler: `sign_in_events.handler.handler`. Tests: `python3 -m unittest discover -s tests -v` from this directory.

User Management's side, and what is and isn't guaranteed, is in [the audit guide](../../docs/services/user-management/audit.md#failed-sign-ins).
