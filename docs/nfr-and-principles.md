# NFR and principle review

| NFR | Responsibility | Evidence / status |
|---|---|---|
| Scalability/performance | Adopted/shared | stateless app, bounded page, indexed query, Hikari pool, ECS target tracking, Aurora v2; load test script pending execution |
| Availability | Adopted/shared | two tasks/AZ subnets, ALB probes, graceful shutdown, two Aurora instances; cloud failover unexecuted |
| Maintainability/extensibility | Adopted | API/domain/infrastructure boundary, versioned contracts, Flyway |
| Consistency | Adopted/shared | DB constraints/version lock/outbox; cross-service race remains an explicit Client protocol dependency |
| Resiliency | Adopted | fail closed on Client/Transaction outages, bounded timeouts, idempotent commands/outbox |
| Usability | Adopted | accessible form, validation, loading/empty/error states, confirmation |
| Observability | Shared | health/prometheus exposure and correlation IDs; dashboards/alarms platform-owned |
| Security | Adopted/shared | local JWT validation, scopes, object authorization, no body authority, indistinguishable 404s |
| Durability | Shared | Aurora backups/PITR config and outbox; restore needs cloud exercise |
| Agility | Adopted | container, CI, backward-compatible migration rule |
| Architecture | Adopted | service-owned schema, no ledger/auth/client/transaction ingestion |
| Segregation | Adopted/shared | one separately deployed stack/state/database per legal entity; shared restricted audit only |
| Automated testing | Adopted | unit/slice/integration tiers; cloud/E2E identity checks remain environment-dependent |

Appendix 1 was unavailable, so its exact ten principles cannot honestly be mapped. Provisional architecture mappings to confirm when supplied: separation of concerns → packages/services; loose coupling → ports/contracts; least privilege → scopes + Client decision; defense in depth → local JWT + ALB; data ownership → account schema; high availability → multi-AZ; elasticity → ECS/Aurora scaling; auditability → outbox; automation → CI/IaC; entity segregation → per-entity stacks. These are not claimed verbatim Appendix principles.

