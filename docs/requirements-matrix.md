# Account Management requirement matrix

Status date: 2026-09-12. “User request §n” refers to the numbered sections in the implementation request. The assignment brief, Appendices 1–3, CRM-base-architecture, Open Items, and Weeks 1–4 were not present in this checkout or the supplied Downloads files; their rows remain **unverified**, not silently inferred. `convention.md` says it is binding only under `services/user-management`, so it is architectural guidance here. `commit-convention.md` governs commit wording only.

| Requirement and exact source | Class | Owner | Implementation | Verification | Result |
|---|---|---|---|---|---|
| Create/delete/list, User request §3 | Mandatory | Account | `AccountController`, `AccountService` | unit/API/integration tests | Implemented; integration test Docker-dependent |
| Fields, User request §4 | Mandatory | Account | `Account`, V1 migration, OpenAPI | validation + repository tests | Implemented |
| Type/status examples non-exhaustive, User request §4 | Mandatory distinction | Account | bounded strings; OpenAPI examples | contract review | Implemented |
| Exact money, User request §4 | Mandatory | Account | `BigDecimal`, `NUMERIC(19,4)`, `@Digits` | validation/DB tests | Implemented; rejects, never rounds |
| OAuth signature/issuer/expiry/client/token type/scopes, User request §5 | Mandatory | Account/shared identity | `SecurityConfig`, method security | security tests + Cognito staging | Code implemented; real Cognito unexecuted |
| Ownership/entity/lifecycle decision, User request §§5–6 | Mandatory | Client + Account | authenticated decision API adapter | mocked integration; contract test pending Client | Account side implemented; shared dependency |
| Deleted/stale user role, User request §5 | Mandatory | User/Client | Client decision must deny; Account never trusts body roles | Client contract test | Contracted; external implementation unverified |
| Admin visibility, Appendix 3 reference in user request §5 | Unresolved | Client/User | no admin bypass; Client must explicitly authorize | permission tests | Conservative decision; Appendix unavailable |
| Client validation race, User request §6 | Mandatory coordination | Client + Account | Client authorization occurs immediately before DB write | failure tests | Window remains; deletion reservation protocol requires Client change |
| Deletion semantics, User request §7 | Mandatory but unspecified | Account | soft tombstone; reference check; idempotent repeat | deletion tests | Implementation decision pending source confirmation |
| Transaction association mismatch, User request §7 | Mandatory issue | Transaction + Account | reference-check port requires Account ID | contract review | Account side implemented; Transaction change not made |
| Reliable audit, User request §8 | Mandatory | Account/shared audit | same-transaction outbox, idempotent event ID | delivery retry tests | Implemented locally; sink/IAM immutability unverified |
| UI states, User request §10 | Mandatory | Frontend | `accounts.html`, CSS/JS | browser E2E | Implemented; automated E2E pending identity harness |
| ALB/ECS/Aurora v2/multi-AZ/autoscaling, User request §9 | Mandatory | Platform | `infra/` | terraform validate + AWS checks | Configuration supplied; cloud checks unexecuted |
| Feature 2 / Feature 3 / Appendices 1–3 | Mandatory source | Shared | this matrix/open issues | source inspection | **Blocked by unavailable source documents** |

## Assignment requirement vs implementation decision

Implementation decisions, not claimed assignment rules: API path `/api/v1`; nonnegative deposits; SGD-only currency; UUID account IDs; `NUMERIC(19,4)`; free-but-bounded account type/status strings; soft deletion; transaction references block deletion; 1.5-second dependency timeout; no authorization caching; admin has no implicit business access; successful read audits are not emitted until the shared policy is confirmed. Proposed operational targets (not assignment targets): 95th percentile under 500 ms excluding dependency latency, two ECS tasks, 0.5–8 ACU, 30-day backups.

## Conflicts and open items

1. Appendix 2 reportedly gives Transaction a Client ID but no Account ID, while account-level transaction reads need an unambiguous association. Client ID alone is insufficient for multi-account clients. Transaction Service must approve and implement an Account ID association/reference endpoint.
2. A local transaction cannot close the validation/deletion race across services. Client Management must implement a short-lived opening reservation or deletion protocol. The current fail-closed check narrows but does not eliminate the race.
3. Appendix 3’s admin activity visibility does not prove unrestricted account read/mutation authority. This service intentionally has no admin bypass.
4. Read and denied-request audit policy, shared audit schema transport/auth, retention/immutability controls, exact performance/RTO/RPO targets, and exhaustive account/status rules need the missing authoritative sources.

