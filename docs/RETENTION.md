# User Management retention

Final DynamoDB audit records have project-lifetime retention. Do not configure
a DynamoDB TTL attribute or a scheduled deletion job for them. `crm_user` rows
and `crm_email_reservation` rows likewise retain the minimal deleted-user
reference and current/former email reservations for the project lifetime.

Operational application logs are separate diagnostic data. Their 30-day
lifecycle is enforced by the deployed ECS/CloudWatch log configuration, which
is outside this repository. The application binds the same value as a
fail-closed guardrail; it does not configure CloudWatch retention itself.

`audit_outbox`, `identity_command_outbox`, and `notification_outbox` are
delivery journals, not final audit storage. Failed records are retained until
authenticated redrive succeeds. Deleting delivered rows requires a separate
approved maintenance design that proves final-store acceptance first.
