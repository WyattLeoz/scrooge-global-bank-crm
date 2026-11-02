# Client Management quality requirements

This retains the requirement categories and ownership from the former compliance record. It is a design/verification reference, not a claim that all cloud acceptance checks have passed. Client, Account and Transaction belong to the same service.

## Non-functional requirements

| ID | Requirement | Responsibility and verification |
| --- | --- | --- |
| NFR 1 | Scalability and performance | Service: bounded pagination, queries and connection use. Platform: application replicas and database capacity scale independently. Verify sustained load; local timings do not establish deployed capacity. |
| NFR 2 | Availability | Service: independent health probes and graceful shutdown. Platform: multi-AZ placement, failover, backup and deployment recovery. Verify these against the deployed configuration. |
| NFR 3 | Maintainability and extensibility | Keep API, domain and infrastructure boundaries, typed contracts and independently deployable service builds; enforce architectural boundaries in tests. |
| NFR 4 | Consistency | Commit business state and durable audit/notification intent atomically. Use version/concurrency constraints; external delivery is eventually consistent and must not undo committed business state. |
| NFR 5 | Resilience | Bound dependency calls, fail closed on unavailable authorization, retry outbox delivery and retain failed events for controlled redrive. Verify recovery and abandoned-reservation handling. |
| NFR 6 | Usability | Service: consistent validation/errors and integration contracts. Frontend: accessible, responsive user journeys. Test these responsibilities separately. |
| NFR 7 | Observability | Correlate requests and errors, minimise sensitive logging, measure request/outbox health and verify the actual deployed alarms and notifications. |
| NFR 8 | Security | Validate access tokens, use current authorization/ownership decisions, protect sensitive payloads and minimise exposed personal data. NRIC/FIN is encrypted with its row bound in, matched by a keyed hash, and shown only masked ([NRIC/FIN handling](README.md#nricfin-handling)). Review transport and least-privilege permissions against actual configuration. |
| NFR 9 | Durability | Preserve persisted business history and audit intent, use soft deletion where required, and verify database restore/recovery. Backup and retention settings are environment-specific. |
| NFR 10 | Delivery agility | Build/test/scan affected services, version contracts and migrations, and release compatible application/schema artifacts through the shared workflows. |
| NFR 11 | Architecture | Client profiles, accounts and imported transaction reads have one owner. User Management remains the separate staff, current authorization and shared-audit owner. |
| NFR 12 | Legal-entity isolation | Bind entity identity to trusted configuration; scope data, uniqueness constraints and audit records to it. Test cross-entity denial. |
| NFR 13 | Automated testing | Cover domain rules, validation, permissions, contracts, PostgreSQL migrations, concurrency and recovery. Identify every fake boundary and keep load/browser/cloud evidence distinct. |

## Project digital principles

| Principle | Application to this service |
| --- | --- |
| Cloud Native First | Independent container/runtime configuration with managed infrastructure. |
| Do Less - Reuse, Build | Reuse established frameworks and managed identity, database and delivery services. |
| Data Centric, Client Focused, and Predictive | Preserve client lifecycle/history for downstream features without exposing credentials or sensitive payloads. |
| Zero Trust Security | Current authenticated authorization, ownership/entity checks and least privilege. |
| Open, Modular, and Unbundled | Explicit service boundaries, standard HTTP contracts and problem details. |
| Automated By Design | CI, schema migration, import and durable outbox processing. |
| All Services Any Channel | Backend contracts support independent clients; presentation remains frontend-owned. |
| All Services, Always Available | Health routing, graceful recovery and cloud failover/restore acceptance. |
| Simple, Reliable and Accessible, for Everyone | Predictable validation/errors and frontend-owned accessibility. |
| Ethical, Explainable, and Sustainable | Minimise personal data; retain meaningful audit evidence and explicit manual-review attestations. |

Use the [test guide](testing.md), [manual-review cases](manual-verification.md) and [load tools](load-testing.md) for local verification. Cloud recovery and deployment remain in the shared operations guide; obsolete resource counts, backup guarantees and historical pass totals from the old record are not current evidence.
