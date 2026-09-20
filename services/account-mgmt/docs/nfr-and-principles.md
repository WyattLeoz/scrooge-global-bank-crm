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

The CS301 Project v18.0 Appendix 1 principles map to this service as follows: Cloud Native First → container, ECS and Aurora; Do Less - Reuse, Build → Spring Boot, Cognito and managed AWS services; Data Centric, Client Focused, and Predictive → account data is keyed to the owning Client context without duplicating Client data; Zero Trust Security → JWT validation plus a Client authorization decision; Open, Modular, and Unbundled → ports, adapters and versioned HTTP contracts; Automated By Design → CI, Testcontainers and Terraform; All Services Any Channel → HTTP APIs usable by the CRM frontend and other approved channels; All Services, Always Available → multi-AZ tasks, load balancing and database redundancy; Simple, Reliable and Accessible, for Everyone → accessible account UI and explicit failure states; Ethical, Explainable, and Sustainable → narrow data ownership, audit events and resource-scaled managed infrastructure. Deployment evidence is still required for claims that depend on AWS runtime behaviour.
