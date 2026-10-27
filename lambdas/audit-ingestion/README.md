# Audit ingestion

Python 3.13 Lambda that validates metadata-only CRM audit events from the shared SQS queue and appends them idempotently to the existing DynamoDB audit table. User Management remains the owner of administrator audit reads.

Architecture and operations are documented in [the centralized audit guide](../../docs/services/user-management/audit.md).
