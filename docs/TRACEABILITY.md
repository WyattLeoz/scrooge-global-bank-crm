# User Management Requirements Traceability

This matrix makes [`USER_MANAGEMENT_SPEC.md`](USER_MANAGEMENT_SPEC.md) the working requirements/architecture source,
with the cited source documents as its evidence. It covers the User Management
service and records external ownership instead of pulling another domain's data
or behavior into this service.

Status values are `planned`, `in progress`, `implemented`, `verified`, or
`external`. An item is not `verified` until its listed evidence has executed.

## Source and interpretation register

| ID | Source | Classification | Binding interpretation |
| --- | --- | --- | --- |
| SRC-01 | [`sources/CS301-Project-v18.0.docx`](sources/CS301-Project-v18.0.docx), Feature 1 and Appendix 2 | mandatory | Feature 1 requires user enrolment, update, disable, OAuth 2.0, MFA, password security and audit records. Its initial two-role wording is superseded by SRC-02. |
| SRC-02 | [`sources/Project-Requirements-Q&A-2627-t1.xlsx`](sources/Project-Requirements-Q&A-2627-t1.xlsx), `UMUser Management` (UM01–UM15) | mandatory clarification | The only roles are Root Admin, Admin and Agent; a user has exactly one role; root creates Admins; only root may create Admins; all deletion is soft. |
| SRC-03 | Project Requirements Q&A, CPM and TM sheets | mandatory clarification | Admins and root do not access client profiles or transactions. Client ownership, reassignment and manual client verification are Client Service responsibilities. |
| SRC-04 | Project Requirements Q&A, LCC and NF sheets | mandatory clarification | Use 100 concurrent users, 100 requests/second, client-side five-second UI response measurement, three audit-delivery retries, project retention, and internal-user accessibility scope. |
| SRC-05 | [`sources/CRM-base-architecture.docx`](sources/CRM-base-architecture.docx), sections 2, 5, 8 and 9 | architecture source | Its single shared Aurora proposal and 500-session figure are superseded where `USER_MANAGEMENT_SPEC.md` says so. Its availability, modularity and quality-attribute guidance remains applicable. |
| SRC-06 | [`USER_MANAGEMENT_SPEC.md`](USER_MANAGEMENT_SPEC.md), sections 2–8 | confirmed project decisions | One global CRM entity; independent service deployment and Aurora cluster; Cognito for credentials/MFA; Aurora for role, status and session validity; private root maintenance workflows. |
| SRC-07 | `docs/CONVENTIONS.md` | binding code standard | Java 25, Spring Boot 4.1, package boundaries, migrations, DTOs, testing tiers, logging and secret rules govern implementation. |

## Feature 1 and User Management requirements

| ID | Requirement / decision | Source | Classification | Owner and implementation location | Verification | Status |
| --- | --- | --- | --- | --- | --- | --- |
| UM-TR-01 | Create invited CRM users; prohibit public registration. | SRC-01, SRC-06 | mandatory + confirmed decision | User Management: create-user API, `CrmUser`, identity-command outbox. | API, duplicate-email concurrency, fake-provider tests. | planned |
| UM-TR-02 | Use one stable, server-generated CRM user ID; preserve it for history. | SRC-01, SRC-06 | mandatory + confirmed decision | User Management: `crm_user`. | JPA/schema integration test. | in progress |
| UM-TR-03 | Support only ROOT_ADMIN, ADMIN and AGENT; enforce exactly one role. Root is never API-assignable. | SRC-02, SRC-06 | mandatory clarification | User Management: role policy, schema constraints, bootstrap command. | Policy and schema tests. | planned |
| UM-TR-04 | Only root may create non-root Admins; Admin/root may create Agents as permitted; Agents cannot self-promote. | SRC-02, SRC-06 | mandatory clarification | User Management: permission policy and create workflow. | Permission-matrix tests. | in progress |
| UM-TR-05 | Update names through explicit permitted workflows; generic updates cannot change role, email, status or other protected fields. | SRC-01, SRC-06 | mandatory + confirmed decision | User Management: `UserProfileService`, `UserController`/`CurrentUserController`, `UpdateUserNameRequest` allowlist and permission policy. | API allow/deny tests (`UserProfileServiceTest`, `UserControllerTest`, `CurrentUserControllerTest`, `UserProfileApiIT`). | verified |
| UM-TR-06 | Disable and re-enable accounts with current authorization; a disabled identity and its history persist. | SRC-01, SRC-06 | mandatory + confirmed decision | User Management: lifecycle service, sessions and identity outbox. | Transaction, permissions and provider-retry tests. | planned |
| UM-TR-07 | Soft-delete Agents and non-root Admins when authorized; deletion is terminal, hidden from normal reads and keeps the email reserved. | SRC-02, SRC-06 | mandatory clarification | User Management: lifecycle service and `crm_user`. | Schema, policy, directory-equivalence and reconciliation tests. | planned |
| UM-TR-08 | Protect the single root: no normal delete, disable, demotion, replacement or API creation path. | SRC-01, SRC-06 | mandatory + confirmed decision | User Management: root policy, singleton constraint and maintenance command. | Deny tests for every operation and schema singleton test. | in progress |
| UM-TR-09 | Bootstrap root only with a private one-off maintenance task; no root-registration endpoint or credential output. | SRC-06 | confirmed decision | User Management image, bootstrap command, infrastructure. | Command idempotency and deployed-role evidence. | planned |
| UM-TR-10 | Use Cognito for OAuth 2.0 authentication, passwords and MFA; never store credentials, tokens, codes or TOTP material in Aurora/logs/audit. | SRC-01, SRC-06, SRC-07 | mandatory + confirmed decision | Security adapter and Cognito adapter. | Static boundary checks, adapter tests and real-Cognito evidence. | planned |
| UM-TR-11 | Require password setup and verified TOTP before `PENDING` becomes `ACTIVE`; onboarding completion is subject-bound and idempotent. | SRC-01, SRC-06 | mandatory + confirmed decision | Onboarding service, Cognito port and `crm_user`. | Fake-provider partial-flow tests and real-provider test. | planned |
| UM-TR-12 | Resend invitations idempotently, with Cognito's one-day temporary credential lifecycle; expiry leaves the account pending. | SRC-06 | confirmed decision | Identity-command outbox and Cognito adapter. | Dispatcher replay and provider contract tests. | planned |
| UM-TR-13 | Provide password-change and reset workflows with Cognito; protect them with current-password/TOTP or verified reset paths and deny unauthorized admin actions. | SRC-01, SRC-06 | mandatory + confirmed decision | Credential-transition service and Cognito adapter. | Permission, crash-recovery and secret-leak tests. | planned |
| UM-TR-14 | Provide lost-TOTP recovery; root recovery is a separate private emergency workflow. | SRC-01, SRC-06 | mandatory + confirmed decision | Recovery service, Cognito adapter and maintenance task. | Permission and recovery-state tests. | planned |
| UM-TR-15 | Establish authoritative CRM sessions from validated `subject`, `origin_jti` and original `auth_time`; never accept a custom browser/session UUID claim. | SRC-06 | confirmed decision | Security principal, session service, authorization-check API. | Concurrent-first-request and refresh-family integration tests. | in progress |
| UM-TR-16 | Enforce 30-minute inactivity and eight-hour absolute session limits; only qualifying user-initiated activity advances inactivity. | SRC-06 | confirmed decision | `SessionPolicy`, `CrmSession`, authorization check. | Boundary unit tests and concurrent activity integration tests. | in progress |
| UM-TR-17 | Logout ends only the current `origin_jti` session; account-wide lifecycle/credential actions terminate all sessions. | SRC-01, SRC-06 | mandatory + confirmed decision | Session lifecycle service and identity-command outbox. | Two-session and replay tests. | planned |
| UM-TR-18 | Recheck current role, status and session validity for every protected request; no cached positive authorization decision and fail closed on check failure. | SRC-01, SRC-06 | mandatory + confirmed decision | Internal authorization-check API and consuming-service contract. | MVC/security and current-state integration tests. | in progress |
| UM-TR-19 | Authenticate internal callers with distinct M2M clients and only `user-management/authorization.check`; human/public tokens cannot use internal APIs. | SRC-01, SRC-06 | mandatory + confirmed decision | Security configuration and principal mapping. | JWT issuer/client/scope slice tests and deployed-token evidence. | in progress |
| UM-TR-20 | Expose Admin/root directory and audit reads; Agents have self-only profile access. Deleted and unknown direct users are indistinguishable on normal reads. | SRC-01, SRC-06 | mandatory + confirmed decision | User reads: `UserDirectoryService`, `UserController`, `CurrentUserController`. Audit reads remain for UM-022. | Pagination, allow/deny and 404-equivalence tests (`UserDirectoryServiceTest`, `UserControllerTest`, `UserProfileApiIT`). | in progress |
| UM-TR-21 | Keep administrator/root business-data access out of this service: no client profile, balance, transaction or ownership data is stored or returned. | SRC-02, SRC-03, SRC-06 | mandatory clarification | Client Service owns client data and ownership mappings; User Management owns only user state. | API response/schema review and cross-service contract tests. | external |
| UM-TR-22 | Promote an Agent only after the Client Service transition block and zero-assignment confirmation; do not automatically choose a replacement Agent. | SRC-02, SRC-03, SRC-06 | confirmed decision | User Management promotion transition; Client Service transition API. | Idempotent cross-service contract and failure tests. | planned |
| UM-TR-23 | Audit registration, CRM login, logout, password/role/status changes and other required outcomes with actor and server time; no audit event for a no-op. | SRC-01, SRC-04, SRC-06 | mandatory + confirmed decision | Audit domain, `audit_outbox`, DynamoDB adapter. | Atomicity, no-op, retry and immutable-write tests. | in progress |
| UM-TR-24 | Commit local business changes with durable audit and identity command records before external calls; retries converge without duplicate effects. | SRC-04, SRC-06 | confirmed decision | Transactional outboxes and dispatchers. Open decision for UM-009/UM-011: who may redrive failed audit events, through which authenticated operational interface, and which audit events record the redrive request and its result. | Crash-window, concurrency and redrive integration tests. | in progress |
| UM-TR-25 | Retain final audit records, email reservations and minimal deleted-user references for the project lifetime; operational logs retain for 30 days separately. | SRC-04, SRC-06, SRC-07 | mandatory clarification | DynamoDB/audit infrastructure and operational logging configuration. | Configuration and deployed-retention evidence. | planned |

## NFRs, project decisions and shared responsibilities

| ID | Requirement / decision | Source | Classification | Owner and implementation location | Verification | Status |
| --- | --- | --- | --- | --- | --- | --- |
| UM-TR-26 | Use one independently deployable User Management service and its own Aurora Serverless v2 cluster; do not read/write another service database. | SRC-05, SRC-06 | confirmed decision | User Management infrastructure and service boundaries. | IaC review and deployed connectivity/IAM evidence. | planned |
| UM-TR-27 | Maintain API/domain/infrastructure separation and provider-neutral ports; isolate AWS SDK types in matching infrastructure packages. | SRC-05, SRC-07 | mandatory architecture standard | Service package structure and architecture tests. | ArchUnit/static import review. | planned |
| UM-TR-28 | Version public and internal APIs; use DTOs, validation and RFC 9457 errors; do not expose entities or secrets. | SRC-06, SRC-07 | confirmed decision + binding standard | OpenAPI, API controllers and error mapping. | OpenAPI validation and MVC tests. | in progress |
| UM-TR-29 | Scale for 100 concurrent users and 100 requests/second; authorization checks target p95 <50 ms server-side and p99 <150 ms; user APIs target p95 <500 ms. | SRC-04, SRC-06 | mandatory clarification + confirmed target | Service, Aurora and ECS sizing; performance suite. | Reproducible load-test report. | planned |
| UM-TR-30 | Measure UI response in the browser within five seconds; it is not an API-round-trip metric. | SRC-04 | mandatory clarification | Frontend owner with User Management flow support. | Browser performance evidence. | external |
| UM-TR-31 | Treat Cognito as a measured dependency; subtract client spans from service time and do not invent a Cognito latency target. | SRC-06 | confirmed decision | Observability configuration and Cognito adapter. | Trace/histogram evidence. | planned |
| UM-TR-32 | Keep protected requests fail-closed during authorization dependency failure; consuming clients use a bounded 250 ms timeout. | SRC-05, SRC-06 | confirmed decision | All consuming services; User Management availability behavior. | Timeout/failover resilience tests. | external |
| UM-TR-33 | Deploy resilient, observable, testable infrastructure: multi-AZ tasks, health checks, backups/restore runbook, metrics/traces and IaC. | SRC-01, SRC-05, SRC-06 | mandatory + architecture source | Infrastructure and operations. | AWS deployment, failover and restore evidence. | planned |
| UM-TR-34 | Internal users may access remotely; enforce Zero Trust validation for every request and do not hard-code region. | SRC-01, SRC-04, SRC-06 | mandatory + clarification | Security/infrastructure configuration. | Security tests and configuration review. | planned |
| UM-TR-35 | Scope accessibility/usability to internal users; client-facing portal work is out of scope. | SRC-04 | mandatory clarification | Frontend owner. | Accessibility review of internal workflows. | external |
| UM-TR-36 | Model one global CRM entity now; do not add tenant columns, entity scopes or multi-entity infrastructure. | SRC-06 | confirmed decision | All service design and infrastructure. | Schema/API/IaC review. | planned |
| UM-TR-37 | Preserve unresolved provenance: LCC06/LCC07 figures are authoritative Q&A clarifications, not requirements found in the brief; confirm provenance at the Week 6 session. | SRC-04, SRC-06 | recorded non-blocking clarification | Project team. | Session outcome recorded in this matrix and plan. | planned |

## Discrepancies resolved by this matrix

| ID | Conflict | Resolution |
| --- | --- | --- |
| DISC-01 | The brief lists two roles; Q&A UM11 lists three. | Use `ROOT_ADMIN`, `ADMIN`, `AGENT`; root is only created by private bootstrap. |
| DISC-02 | Appendix 3 Admin Dashboard suggests client-account and transaction actions. | Q&A UM04, CPM and TM answers prevail: Admin/root manage users only and receive no client/transaction data. |
| DISC-03 | Base architecture proposes a shared Aurora cluster and 500 sessions. | Use a dedicated Aurora Serverless v2 cluster per service and the Q&A's 100 concurrent users/100 requests per second. |
| DISC-04 | The brief says root cannot be deleted but does not define routine disable/demotion. | Normal APIs deny root delete, disable, demotion and replacement; only private emergency recovery can temporarily disable it. |
| DISC-05 | The brief names Disable User while also saying Admins can be deleted. | Disable is reversible when authorized; soft deletion is irreversible and retains the user/history. |
