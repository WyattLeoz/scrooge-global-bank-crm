# Outreach caller and shared audit: checkpoint 1

`COGNITO_OUTREACH_SERVICE_CLIENT_ID` optionally registers `OUTREACH_SERVICE`. Missing or blank
configuration leaves outreach denied; existing required caller registrations remain required.
The ID must be unique across machine/human clients. Authorization checks require
`user-management/authorization.check`; audit ingestion requires `user-management/audit-events.write`.
Caller/source comes from the verified machine token, never a body field. Audit source
`ENGAGEMENT_OUTREACH` requires encrypted payloads and only its approved client/campaign actions.
Existing audit-source permissions and human/session checks retain their behavior.

See [verification](../../../docs/features/engagement-outreach/verification.md)
for local results and limits, and
[the infrastructure handoff](../../../docs/features/engagement-outreach/checkpoint-4-infrastructure-handoff.md)
for configuration. No outreach snapshot or infrastructure work is included.
