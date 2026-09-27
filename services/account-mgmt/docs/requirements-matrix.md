# Account Management requirement matrix

Status date: 2026-09-20. “User request §n” refers to the numbered sections in the implementation request. The CS301 Project v18.0 brief and Appendices 1–3 were reviewed on 2026-09-15. CRM-base-architecture, Open Items, and Weeks 1–4 are not part of this checkout and remain unverified. `convention.md` says it is binding only under `services/user-management`, so it is architectural guidance here. `commit-convention.md` governs commit wording only.

| Requirement and exact source | Class | Owner | Implementation | Verification | Result |
|---|---|---|---|---|---|
| Create/delete/list, User request §3 | Mandatory | Account | `AccountController`, `AccountService` | unit/API/integration tests | Implemented; integration test Docker-dependent |
| Create and delete account, Project v18 Feature 2 | Mandatory | Account | `POST /api/v1/accounts`, `DELETE /api/v1/accounts/{accountId}` | API and domain tests | Implemented with versioned paths; brief shows unversioned `/api/accounts` paths |
| Fields, User request §4 | Mandatory | Account | `Account`, V1 migration, OpenAPI | validation + repository tests | Implemented |
| Account fields, Project v18 Appendix 2 | Mandatory | Account | entity, DTO, migration, OpenAPI | validation and schema tests | All listed fields implemented |
| Type/status examples non-exhaustive, User request §4 | Mandatory distinction | Account | bounded strings; OpenAPI examples | contract review | Implemented |
| Exact money, User request §4 | Mandatory | Account | `BigDecimal`, `NUMERIC(19,4)`, `@Digits` | validation/DB tests | Implemented; rejects, never rounds |
| OAuth signature/issuer/expiry/client/token type/scopes, User request §5 | Mandatory | Account/shared identity | `SecurityConfig`, method security | security tests + Cognito staging | Code implemented; real Cognito unexecuted |
| Ownership/entity/lifecycle decision, User request §§5–6 | Mandatory | Client + Account | machine-authenticated access-decision adapter | domain, workflow, and canonical-contract tests | Implemented for Account reads/deletion; no implicit admin bypass |
| Deleted/stale user role, User request §5 | Mandatory | User/Client | Client decision must deny; Account never trusts body roles | Client contract test | Contracted; external implementation unverified |
| Admin and agent access, Project v18 roles and Appendix 3 | Mandatory/shared | User + Client + Account | Account trusts token claims and Client authorization decision; no implicit admin bypass | permission tests + cross-service contract | Agent ownership is delegated correctly; exact admin account permissions still need a shared policy decision |
| Client validation race, User request §6 | Mandatory coordination | Client + Account | eligibility, timed reservation, atomic Account/audit/commit-outbox persistence, durable commit retry, active-account summary | workflow, state-transition, summary, and dispatcher tests | Implemented; late confirmation converges after lease expiry and Client deletion remains account-guarded |
| Deletion semantics, Project v18 Feature 2 | Mandatory | Account | guarded, idempotent soft tombstone | deletion tests | Behaviour preserves auditability but differs from the brief's plain-language “deletes ... from the database”; confirm whether physical deletion is assessed literally |
| Transaction association mismatch, User request §7 | Mandatory issue | Transaction + Account | reference-check port requires Account ID | contract review | Account side implemented; Transaction change not made |
| Account create/delete audit, Project v18 Feature 2 and global audit rule | Mandatory | Account/shared audit | same-transaction outbox with actor, client/account IDs, action, time, outcome and correlation data | mutation, canonical adapter, and delivery state tests | Canonical delivery goes to the User Management-owned store over OAuth (`audit-events.write`) with identical-replay/conflict classification, 3-attempt backoff, retained failures and redrive; owner immutability and access controls remain AWS-unverified |
| Read audit, Project v18 Appendix 2 CRUD audit description | Mandatory | Account/shared audit | successful account GET and client account-list operations write transactional outbox events | domain and schema tests | Implemented for successful reads; denied requests remain operational/security logs until a shared audit policy defines their event shape |
| UI states, User request §10 | Mandatory | Frontend | `accounts.html`, CSS/JS | browser E2E | Implemented; automated E2E pending identity harness |
| ALB/ECS/Aurora v2/multi-AZ/autoscaling, User request §9 | Mandatory | Platform | `infra/` | terraform validate + AWS checks | Configuration supplied; cloud checks unexecuted |
| Mandatory scalability, availability and maintainability NFRs, Project v18 | Mandatory | Platform + Account | ALB, ECS autoscaling, Aurora v2 scaling/multi-AZ/backups, modular API and CI/IaC | Terraform validation + AWS exercises | Configuration present; deployment, load, failover and restore remain unexecuted |
| Feature boundaries, Project v18 Features 1–3 | Mandatory | Shared | separate User, Client, Account and Transaction services | architecture review | Account implementation stays within Feature 2; it does not implement authentication, client identity verification or transaction ingestion |

## Assignment requirement vs implementation decision

Implementation decisions beyond the assignment's exact wording: API path `/api/v1`; nonnegative deposits; UUID account IDs; `NUMERIC(19,4)`; free-but-bounded account type/status strings; soft deletion; transaction references block deletion; 1.5-second dependency timeout; no authorization caching; admin has no implicit business access. SGD is directly supported by Appendix 2. Proposed operational targets (not assignment targets): 95th percentile under 500 ms excluding dependency latency, two ECS tasks, 0.5–8 ACU, 30-day backups.

## Conflicts and open items

1. Appendix 2 gives Transaction a Client ID but no Account ID, while this service's deletion guard requests references by Account ID. Client ID alone is insufficient for multi-account clients. Transaction Service must approve an Account ID association/reference contract, or the deletion rule must be reconsidered.
2. Account creation uses Client Management's short-lived reservation protocol. Client deletion uses Account's machine-authenticated `GET /internal/v1/client-account-summaries/{clientId}` and fails closed if Account cannot provide the active-account count. Cross-service deployment verification remains required.
3. Appendix 3’s admin activity visibility does not prove unrestricted account read/mutation authority. This service intentionally has no admin bypass.
4. Successful reads are audited because Appendix 2 describes audit logs in CRUD terms. Denied-request audit policy and retention for higher-volume read events still require agreement with the shared audit service.
5. The brief specifies `/api/accounts` while the service exposes `/api/v1/accounts`. The team accepted explicit API versioning as its convention.
6. The brief gives examples, rather than exhaustive allowed values, for account type and status. The current bounded strings preserve that openness.
