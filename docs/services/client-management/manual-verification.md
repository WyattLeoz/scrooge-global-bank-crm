# Manual client identity review

An owning Agent records a manual identity review of the client's current profile. The review includes explicit findings, attestation, a non-sensitive reference and the reviewed profile version. A passing review approves that profile and records audit/notification intent; a failed review remains on record without approval. Editing the profile clears approval and requires a fresh review/reference.

No client login, document image or identification number is collected by this review workflow. The client's NRIC/FIN is recorded on the profile when the client is created, and the onboarding document checks compare it with the identity card. When that comparison is "can't tell" (no number recorded, none read, or a wrong check letter), the client waits here for review. The document-reading checks do not prove authenticity.

Use the [Client Management contract](../../../services/client-management/openapi/client-management-v1.json) for request fields and error/retry behaviour. Verify ownership, stale-profile handling, failed-review retention, approval invalidation after edits and durable audit intent. Administrators have read-only client access and cannot submit a business review.
