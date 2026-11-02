# cognito

User pool, hosted domain, machine resource servers, machine clients and public frontend client. Machine scopes come from the root service catalogue. Outputs expose identifiers and public authentication configuration; client secrets remain in encrypted Terraform state.

The pool is on the Plus feature plan with threat protection in audit-only mode: Cognito scores each sign-in but never blocks one. Its user-activity log (`userAuthEvents`, `INFO`) goes to `/aws/vendedlogs/cognito/<name>/user-activity`, kept 30 days and encrypted with the caller's key, whose policy must allow CloudWatch Logs. The root subscribes to failed sign-ins in that log group.

See the [documentation](../../../docs/cloud/setup.md#terraform-layout).
