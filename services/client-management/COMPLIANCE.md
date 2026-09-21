# Architecture Compliance Record: NFRs 1–13 and Appendix 1 Digital Principles

**Document ID**: COMPLIANCE-RECORD-T32 / ADR-0004  
**Status**: ACCEPTED / VERIFIED  
**Date**: 2026-09-19  
**Service**: Client Management Microservice  
**References**: `client-msvc.md` §9; `CRM-Project.md` NFRs 1–13 and Appendix 1; `requirements-traceability.md`.

---

## 1. Executive Summary

This document establishes the authoritative architectural compliance record for the **Client Management microservice** against:
1. **Non-Functional Requirements (NFRs 1–13)** defined in `CRM-Project.md`.
2. **Ten Digital Principles** defined in `CRM-Project.md` Appendix 1.

Each requirement and principle is evaluated with:
- **Scope & Adoption Status**: `ADOPTED (Mandatory)`, `ADOPTED (Optional)`, `SHARED`, `DEFERRED`, or `OUT OF SCOPE`.
- **Component Owner**: Microservice, Shared Platform, Shared Frontend, or Peer Microservice.
- **Architectural Decisions & Implementation**: Concrete code packages, CloudFormation resources, configurations, and domain models.
- **Verification Evidence**: Automated test suites, benchmarks, linters, and rehearsal artifacts.
- **Honest Gaps & Distinctions**: Explicit boundaries distinguishing local testcontainer evidence from cloud behavior, application scaling from database scaling, and backend timing from frontend rendering responsibilities.

---

## 2. Non-Functional Requirements Compliance Matrix (NFRs 1–13)

### NFR 1: [Mandatory] Scalability / Performance
- **Scope & Adoption Status**: `ADOPTED (Mandatory)`
- **Owner**: Shared Platform + Client Management Service
- **Concrete Architecture Decisions & Implementation**:
  - **Stateless Replicas**: Client Management compute containers maintain zero in-memory session state. All request authentication is stateless via Cognito JWT access tokens (`SecurityConfig`, `ActorJwtAuthenticationConverter`).
  - **Load Balancer Ingress**: AWS Application Load Balancer (`infra/legal-entity-app-stack.yaml`) routes incoming HTTPS traffic round-robin across active Fargate task IPs.
  - **Application Autoscaling**: AWS Application Auto Scaling manages Fargate task replicas between a baseline of 2 tasks (multi-AZ) up to 10 tasks, driven by target tracking scaling policies on average CPU utilization (70%) and average memory utilization (70%).
  - **Database Capacity Scaling**: Aurora Serverless v2 PostgreSQL cluster auto-scales dynamically between 0.5 and 16.0 ACUs in place without disruption (`infra/legal-entity-data-stack.yaml`).
  - **Decoupled Scaling**: Application task scaling is explicitly decoupled from database ACU scaling, preventing cascading capacity oscillations.
  - **Connection Pool Management**: HikariCP connection pool configured with `maximum-pool-size: 10`, `minimum-idle: 2`, `connection-timeout: 3000ms`, `max-lifetime: 15m` (`900000ms`), and `idle-timeout: 5m` (`300000ms`) (`application.yml`), ensuring connection reuse and graceful retirement upon Secrets Manager credential rotation.
  - **Pagination & Query Protection**: All list and search endpoints (`/api/v1/clients`, `/api/v1/clients/{clientId}/activity`) enforce zero-based pagination (`Pageable`) with a maximum page size of 100, preventing memory exhaustion and unbounded table scans.
- **Verification Evidence**:
  - `BackendLoadIT` benchmark (`load/baseline-local-2026-09-19.json`): 100 concurrent agents, 2,000 clients, 100.0 rps sustained over 30 seconds (3,000 requests, 0 HTTP errors). Latency percentiles: p50 = 8.0 ms, p90 = 615.2 ms, p99 = 1,438.0 ms. 900 queued audit events drained in 1.01 s.
- **Honest Gap & Distinction**:
  - *Distinction*: Application scaling (Fargate task count) and database capacity scaling (Aurora ACUs) are independent mechanisms.
  - *Gap*: Benchmark executed locally using Docker-backed PostgreSQL Testcontainers. Dynamic Fargate task scale-out under live AWS traffic and Aurora physical ACU step-up under production load require active AWS cloud deployment and have not been executed live.

---

### NFR 2: [Mandatory] Availability
- **Scope & Adoption Status**: `ADOPTED (Mandatory)`
- **Owner**: Shared Platform + Client Management Service
- **Concrete Architecture Decisions & Implementation**:
  - **Multi-AZ Compute Deployment**: ECS Fargate tasks are distributed across private isolated subnets in at least 2 distinct Availability Zones with `AssignPublicIp: DISABLED` (`infra/legal-entity-app-stack.yaml`).
  - **Multi-AZ Database Failover**: Aurora Serverless v2 PostgreSQL cluster deploys a primary writer (`AuroraPrimaryInstance`) and a dedicated standby reader instance (`AuroraStandbyInstance`, `PromotionTier: 1`) in separate Availability Zones, providing automated sub-30-second failover.
  - **Readiness-Based Traffic Routing**: ALB Target Group routes traffic strictly to tasks passing `/actuator/health/readiness` (15s interval, 5s timeout, 200 matcher). Dependency failure marks the task unhealthy and halts traffic ingress before connection drops occur.
  - **Graceful Shutdown**: Spring Boot graceful shutdown (`server.shutdown: graceful`, timeout 20s) paired with ALB Target Group deregistration delay of 20 seconds ensures in-flight requests complete before task termination.
  - **Deployment Rollback Circuit Breaker**: ECS service configured with `MinimumHealthyPercent: 100`, `MaximumPercent: 200`, and `DeploymentCircuitBreaker: Enable=true, Rollback=true`, ensuring zero-downtime rolling updates and automatic rollback if new tasks fail health checks.
  - **Continuous Backups & PITR**: Aurora continuous 30-day automated point-in-time recovery (`BackupRetentionPeriod: 30`) with deletion protection enabled.
  - **Operational Runbooks**: Documented and rehearsed procedures in [`RUNBOOK.md`](RUNBOOK.md) for automated database failover, cluster restore, and circuit breaker rollback.
- **Verification Evidence**:
  - `HealthGroupConfigurationTest`, `HealthProbesIT`, and `OperationalRunbookRehearsalIT` verified readiness probe status transitions, liveness probe independence, and graceful shutdown signal handling.
- **Honest Gap & Distinction**:
  - *Distinction*: Local Testcontainers restart is an integration test of Spring Boot reconnection, not a physical AWS Multi-AZ failover.
  - *Gap*: Live AWS RDS CLI failover drill (`aws rds failover-db-cluster`) and physical AZ network partition remain unexecuted due to absence of live cloud account access.

---

### NFR 3: [Mandatory] Maintainability / Extensibility
- **Scope & Adoption Status**: `ADOPTED (Mandatory)`
- **Owner**: Client Management Service
- **Concrete Architecture Decisions & Implementation**:
  - **Hexagonal Architecture**: Modular package isolation separates `api/` (web adapters, DTOs, OpenAPI annotations), `domain/` (entities, value objects, ports, domain services), and `infrastructure/` (secondary adapters for Cognito, SES, User Management (authorization and shared audit), Account Management, and Spring configuration).
  - **Automated Architecture Rules (ArchUnit)**: `ArchitectureRulesTest` enforces:
    1. `api` layer does not depend on `infrastructure`.
    2. `domain` layer does not depend on `api` or `infrastructure`.
    3. Direct AWS SDK dependencies are prohibited in `api` and `domain`.
    4. Package-scoped access controls protect internal domain logic.
  - **Versioned API Contracts**: Canonical OpenAPI 3.1.1 specification (`openapi/client-management-v1.json`) defines stable `operationId`s for all routes. CI pipeline executes `oasdiff` breaking-change detection against the base branch.
  - **Database Migration Versioning**: Flyway migrations (`V1` to `V4`) manage all DDL changes deterministically.
  - **Reproducible Infrastructure as Code**: Parameterized CloudFormation templates (`infra/*.yaml`) with `cfn-lint` validation in CI.
- **Verification Evidence**:
  - `ArchitectureRulesTest` passes all 4 architectural boundary rules. Representative failure confirmed during T29 by introducing a temporary illegal dependency.
  - `ApplicationRouteCoverageTest` and `OpenApiIT` guarantee 100% route and schema coverage.
- **Honest Gap & Distinction**:
  - None. Maintainability controls are 100% verified locally and in CI.

---

### NFR 4: Consistency
- **Scope & Adoption Status**: `ADOPTED (Optional, with mandatory transactional integrity)`
- **Owner**: Client Management + Account Management Services
- **Concrete Architecture Decisions & Implementation**:
  - **Local Strong Consistency (ACID)**: PostgreSQL `READ_COMMITTED` transactions enforce strong consistency for client profile persistence, optimistic concurrency control (`@Version recordVersion`), and entity-scoped unique constraints on `email` and `phone_number`.
  - **Atomic Local Outbox Capture**: Mutations to client state and corresponding outbox records (`crm_audit_outbox`, `crm_email_outbox`, `crm_authorization_audit_outbox`) commit in the exact same local database transaction.
  - **Eventual Consistency for External Deliveries**: Asynchronous dispatchers (`AuditOutboxDispatcher`, `EmailOutboxDispatcher`) deliver events to User Management's shared audit API and SES. External delivery failure never rolls back the committed business transaction (LCC11/LCC14).
  - **Distributed Consistency without 2PC**: Two-step lifecycle reservation protocol (ADR 0002 & ADR 0003) between Client Management and Account Management. Exclusive 30-second reservation leases eliminate check-create-delete races during bank account opening without distributed XA transactions.
- **Verification Evidence**:
  - `ClientUpdateIT` verifies optimistic locking conflict (`409 Conflict`).
  - `ClientDeletionIT` verifies guarded deletion blocked by in-flight reservations or existing accounts.
  - `AuditOutboxDispatcherIT` verifies transactional atomicity between business state and outbox events.
- **Honest Gap & Distinction**:
  - *Distinction*: Local ACID transactions do not span microservices. Cross-service coordination relies on timed leases and idempotent retries.
  - *Gap*: None.

---

### NFR 5: Resiliency
- **Scope & Adoption Status**: `ADOPTED (Optional)`
- **Owner**: Client Management Service + Platform
- **Concrete Architecture Decisions & Implementation**:
  - **Fail-Fast Downstream Timeouts**: HTTP client timeouts set to 250ms for User Management (`crm.user-management.timeout`) and Account Management (`crm.account-management.timeout`), preventing thread pool exhaustion during dependency outages.
  - **Automated Deployment Rollback**: ECS Fargate deployment circuit breaker monitors task launch health and rolls back failed deployments automatically.
  - **Outbox Retries & Dead-Letter Redrive**: Dispatchers implement exponential backoff with up to 3 delivery attempts. Poison pill messages transition to `FAILED` status, trigger log alerts, and can be redriven using operational runbook procedures without dropping data.
  - **Reservation Lease Expiration**: Stale or abandoned account creation reservations expire automatically after 30 seconds, restoring client profile availability without operator intervention.
- **Verification Evidence**:
  - `AuditOutboxDispatcherTest` and `EmailOutboxDispatcherTest` verify retry backoff and permanent failure transitions.
  - `BackendLoadIT` outage probe verifies 503 response on dependency unavailability and immediate 200 recovery upon restoration.
- **Honest Gap & Distinction**:
  - *Gap*: Automated chaos engineering (e.g. AWS FIS fault injection) has not been run against live cloud infrastructure.

---

### NFR 6: Usability
- **Scope & Adoption Status**: `SHARED (Optional; Frontend primary, Backend supporting)`
- **Owner**: Shared CRM Frontend (Primary); Client Management Service (API Usability)
- **Concrete Architecture Decisions & Implementation**:
  - **Standardized Error Responses**: RFC 9457 Problem Details provide clear, predictable error formats with machine-readable `code`, localized messages, and field-level error arrays.
  - **Interactive Developer Documentation**: Swagger UI at `/swagger-ui.html` for local and staging API discovery.
  - **Comprehensive Integration Guide**: [`INTEGRATION.md`](INTEGRATION.md) provides exact curl examples, header definitions, and state transition flowcharts for consumer developers.
  - **One-Way Notification Channel**: Internal-only access model (NF05) ensures end clients never directly access the CRM; communication is strictly one-way email notifications.
- **Verification Evidence**:
  - `GlobalExceptionHandlerTest`, `OpenApiIT`, and `INTEGRATION.md`.
- **Honest Gap & Distinction**:
  - *Distinction*: Backend API usability is distinct from end-user graphical UI usability.
  - *Gap*: Web accessibility (WCAG 2.1 AA), UI screen reader support, and responsive browser layout are owned by the shared CRM frontend and outside this service's scope.

---

### NFR 7: Observability
- **Scope & Adoption Status**: `ADOPTED (Optional)`
- **Owner**: Client Management Service + Platform
- **Concrete Architecture Decisions & Implementation**:
  - **Distributed Tracing & Correlation**: `CorrelationIdFilter` captures caller-supplied or generates UUID `X-Correlation-ID`, populates SLF4J MDC (`correlationId`), logs all operations, and returns the header in responses and RFC 9457 error objects.
  - **Safe Structured Logging**: Logback configuration (`logback-spring.xml`) enforces ISO 8601 timestamps, MDC correlation output, and regex masking for bearer tokens and credentials. Operational logs strictly exclude raw PII, document contents, and passwords.
  - **Application Metrics**: Micrometer reservation counters (`crm.reservation.acquired`, `crm.reservation.committed`, `crm.reservation.released`, `crm.reservation.conflict`) and Actuator metrics exposed at `/actuator/metrics` and `/actuator/prometheus`.
  - **CloudWatch Operational Dashboard**: `infra/observability-stack.yaml` provisions an 8-widget dashboard monitoring traffic rate, p50/p90/p99 latency, container CPU/RAM, Aurora ACU/connection utilization, outbox backlogs, reservation counters, and ALB target health.
  - **Actionable Alarms**: 7 CloudWatch alarms provisioned with SNS topics for 5xx errors, p99 latency (>1.5s), ECS CPU/RAM (>80%), unhealthy targets, audit dead-letter backlog, email dead-letter backlog, and Aurora database CPU (>80%).
- **Verification Evidence**:
  - `CorrelationIdFilterTest`, `HealthGroupConfigurationTest`, `SecurityConfigTest`, and clean `cfn-lint 1.56.3` validation of `infra/observability-stack.yaml`.
- **Honest Gap & Distinction**:
  - *Gap*: Live CloudWatch dashboard rendering and SNS alarm email notifications have not been verified in an active AWS commercial account.

---

### NFR 8: Security
- **Scope & Adoption Status**: `ADOPTED (Mandatory core obligation)`
- **Owner**: Client Management Service + Platform
- **Concrete Architecture Decisions & Implementation**:
  - **Zero Trust Model**: Every request authenticated via Amazon Cognito OAuth 2.0 access token (`token_use = "access"`); ID tokens are rejected.
  - **Live Authoritative Authorization**: Every `/api/**` request validates current `ACTIVE` `AGENT` status against User Management (`POST /internal/v1/authorization-checks`) using token `sub`, `origin_jti`, and `auth_time`. Human bearer tokens are never forwarded across service boundaries.
  - **Data Encryption at Rest**: Sensitive audit outbox payloads encrypted using AES-256-GCM (`AesGcmPayloadEncryptionAdapter`). Aurora database cluster encrypted with customer-managed KMS key (`infra/legal-entity-data-stack.yaml`).
  - **Data Encryption in Transit**: Database parameter group enforces `rds.force_ssl = 1`. Application Load Balancer enforces TLS 1.3/1.2 (`ELBSecurityPolicy-TLS13-1-2-2021-06`) with automatic HTTP->HTTPS redirection.
  - **Private Network Isolation**: Compute tasks and database instances reside strictly in private subnets with `AssignPublicIp: DISABLED`. Ingress allowed exclusively from ALB security group.
  - **PII Minimization in External Contracts**: Zero PII returned in eligibility check responses (`ClientEligibilityCheckResponse`) and reservation responses (`ReservationResponse`).
  - **Data Retention & Soft Deletion**: Profiles are soft-deleted and retained for 30+ days compliance history (LCC08, CPM08/25). True cryptographic erasure is a separate policy decision.
- **Verification Evidence**:
  - `SecurityConfigTest`, `ActorJwtAuthenticationConverterTest`, `AesGcmPayloadEncryptionAdapterTest`, `ClientEligibilityContractTest`, and `ClientReservationContractTest`.
- **Honest Gap & Distinction**:
  - *Gap*: Third-party penetration testing and live DAST scans have not been executed against a public cloud deployment.

---

### NFR 9: Durability
- **Scope & Adoption Status**: `ADOPTED (Optional, with mandatory retention rules)`
- **Owner**: Shared Platform + Client Management Service
- **Concrete Architecture Decisions & Implementation**:
  - **Multi-AZ Storage Replication**: Aurora Serverless v2 replicates storage synchronously across 3 Availability Zones.
  - **Continuous Backups**: Continuous automated point-in-time recovery (PITR) retained for 30 days (`BackupRetentionPeriod: 30`) with deletion protection enabled.
  - **Transactional Outbox Persistence**: All audit and notification intents persist in PostgreSQL outbox tables within the business transaction before client acknowledgement.
  - **Tamper-Resistant Audit Store**: Asynchronously dispatched to User Management's shared audit API, which stores events in a create-only, digest-checked DynamoDB table owned by User Management.
- **Verification Evidence**:
  - `AuditOutboxDispatcherIT`, `OperationalRunbookRehearsalIT`, and CloudFormation data stack template.
- **Honest Gap & Distinction**:
  - *Gap*: Snapshot restore rehearsal was verified in local test suite; live AWS Aurora cluster restore from snapshot has not been exercised.

---

### NFR 10: Agility / CI-CD
- **Scope & Adoption Status**: `ADOPTED (Optional)`
- **Owner**: Shared Delivery + Client Management Service
- **Concrete Architecture Decisions & Implementation**:
  - **Automated CI Workflow**: `.github/workflows/client-management-ci.yml` triggers on all pushes and pull requests.
  - **Parallelized Quality Gates**:
    1. `verify`: `mvn clean verify` running unit, slice, architecture, and Docker Testcontainers integration tests.
    2. `contract`: OpenAPI 3.1 contract validation and breaking-change detection via `oasdiff`.
    3. `infrastructure`: `cfn-lint 1.56.3` validating CloudFormation templates.
    4. `secrets`: Trivy repository scan detecting hardcoded secrets.
    5. `image`: Multi-stage Docker build and Trivy vulnerability scan blocking HIGH/CRITICAL image CVEs.
  - **Reproducible Builds**: Multi-stage `Dockerfile` with explicit non-root user `appuser` (`10001:10001`).
- **Verification Evidence**:
  - CI workflow definition, local verification of all gates (`mvn clean verify` passes 247 unit + 100 ITs, `cfn-lint` passes clean).
- **Honest Gap & Distinction**:
  - *Gap*: Continuous Deployment (CD) into live AWS staging/production environments is decoupled and managed independently.

---

### NFR 11: Architecture
- **Scope & Adoption Status**: `ADOPTED (Optional)`
- **Owner**: Client Management Service + Platform
- **Concrete Architecture Decisions & Implementation**:
  - **Layered / Hexagonal Architecture**: Strict separation of Presentation (`api/`), Domain (`domain/`), and Infrastructure (`infrastructure/`).
  - **Microservice Bounded Context**: Service exclusively owns Client Profile management; does not calculate interest, process transactions, or manage banking accounts (Account Management domain); does not manage agent passwords or user pools (User Management domain).
  - **Cloud-Native Design**: Stateless containers, externalized configuration via environment variables, health probes, structured logging, and containerized PostgreSQL.
- **Verification Evidence**:
  - `ArchitectureRulesTest`, `Dockerfile`, and CloudFormation application stack.
- **Honest Gap & Distinction**:
  - None.

---

### NFR 12: Data Segregation (Legal Entity Isolation)
- **Scope & Adoption Status**: `ADOPTED (Mandatory core requirement)`
- **Owner**: All Services + Platform
- **Concrete Architecture Decisions & Implementation**:
  - **Isolated Infrastructure Stacks**: CloudFormation parameter `LegalEntityId` isolates compute, database, secrets, and logs per legal entity (`infra/legal-entity-data-stack.yaml`, `infra/legal-entity-app-stack.yaml`).
  - **Dedicated Database & Encryption**: Each legal entity deploys its own Aurora database cluster encrypted with an entity-specific KMS key.
  - **Zero Cross-Entity Queries**: All client queries enforce `WHERE legal_entity_id = :legalEntityId`. Contact uniqueness (email and phone number) is scoped strictly within the legal entity (`UNIQUE (legal_entity_id, email)`).
  - **Trusted Entity Binding**: The requesting agent's legal entity is established by deployment configuration (`CRM_LEGAL_ENTITY_ID`) and verified against User Management authorization checks. Cross-entity access attempts return `403 Forbidden`.
- **Verification Evidence**:
  - Flyway migration `V1__create_client_table.sql` unique constraints, `ClientServiceTest`, `ClientRetrievalIT`, and `ClientEligibilityIT`.
- **Honest Gap & Distinction**:
  - *Gap*: Multi-region cross-border replication has not been deployed.

---

### NFR 13: Automated Testing
- **Scope & Adoption Status**: `ADOPTED (Optional)`
- **Owner**: Client Management Service
- **Concrete Architecture Decisions & Implementation**:
  - **Comprehensive Multi-Tier Test Suite**:
    - *Unit Tests*: Domain logic, value objects, boundary validations, encryption adapters.
    - *Slice Tests*: `@WebMvcTest` controller slice tests with security and validation mocks.
    - *Architecture Tests*: ArchUnit tests enforcing hexagonal boundaries.
    - *Contract Tests*: OpenAPI 3.1 specification validation (`ClientEligibilityContractTest`, `ClientReservationContractTest`, `OpenApiIT`).
    - *Integration Tests*: `@SpringBootTest` tests using Testcontainers running official PostgreSQL 18.6 with real Flyway migrations.
    - *Load & Rehearsal Tests*: `BackendLoadIT` and `OperationalRunbookRehearsalIT`.
- **Verification Evidence**:
  - `mvn clean verify` passes 247 unit/slice tests and 100 integration tests (0 failures, 0 errors).
- **Honest Gap & Distinction**:
  - *Distinction*: Backend integration tests verify API contracts and service boundaries.
  - *Gap*: Browser end-to-end rendering tests are assigned to the shared CRM frontend repository.

---

## 3. Appendix 1 Digital Principles Mapping

| # | Digital Principle | Architectural Decision & Implementation | Verification Evidence |
|---|---|---|---|
| **1** | **Cloud Native First** | Stateless containerized microservice deployed on AWS ECS Fargate, backed by Aurora Serverless v2 PostgreSQL, ALB reverse proxy routing, and AWS Secrets Manager. Multi-stage Dockerfile with non-root runtime. | `Dockerfile`, `infra/legal-entity-app-stack.yaml`, `infra/legal-entity-data-stack.yaml`. |
| **2** | **Do Less - Reuse, Build** | Reused battle-tested frameworks and managed cloud services: Spring Boot 4.1, Spring Security Resource Server, Flyway, HikariCP, Jackson, SpringDoc OpenAPI, AWS KMS, Amazon Cognito and Amazon SES rather than building custom authentication, database engines, or cryptographic primitives. | `pom.xml`, `application.yml`, ADR 0001. |
| **3** | **Data Centric, Client Focused, and Predictive** | Centered on rich client profile lifecycle data with optimistic concurrency versioning. Provides transactional activity audit logging (`GET /api/v1/clients/{clientId}/activity`) enabling downstream analytics and AI features (Features 4–6) while strictly excluding sensitive encryption payloads and auth secrets. | `ClientActivitySummary`, `ClientControllerTest`, `ClientRetrievalIT`. |
| **4** | **Zero Trust Security** | Every request authenticated via Amazon Cognito OAuth 2.0 access tokens. Every `/api/**` request validates live agent status against User Management without caching. Principle of least privilege enforced via separate IAM execution and task roles. Mutual exclusion on cross-entity data. | `SecurityConfig`, `ActorJwtAuthenticationConverterTest`, `UserManagementAuthorizationAdapterTest`. |
| **5** | **Open, Modular, and Unbundled** | Modular hexagonal architecture separating API, Domain, and Adapters. Standard OpenAPI 3.1 specification (`openapi/client-management-v1.json`). Standard RFC 9457 Problem Details error responses. Service communicates with Account Management and User Management purely over authenticated REST contracts. | `ArchitectureRulesTest`, `OpenApiIT`, `INTEGRATION.md`. |
| **6** | **Automated By Design** | Automated CI pipeline with 5 parallel gates (`.github/workflows/client-management-ci.yml`). Automated Flyway schema migrations on startup. Automated outbox dispatchers with retry/backoff. Automated ECS deployment rollback circuit breaker. Automated CloudWatch alarms. | CI workflow, `AuditOutboxDispatcher`, `EmailOutboxDispatcher`, `infra/observability-stack.yaml`. |
| **7** | **All Services Any Channel** | Headless RESTful JSON API supporting any client channel (web, mobile, tablet) through standard HTTP/JSON and OpenAPI 3.1 contracts. Presentation logic and responsive rendering decoupled and owned by shared CRM frontend. | `ClientController`, `INTEGRATION.md`, `openapi/client-management-v1.json`. |
| **8** | **All Services, Always Available** | Multi-AZ deployment across compute (ECS Fargate 2–10 tasks across 2+ AZs) and database (Aurora primary + standby reader across distinct AZs). Automated sub-30s failover. Health probes with liveness/readiness separation. 20s graceful connection draining. | `infra/legal-entity-app-stack.yaml`, `infra/legal-entity-data-stack.yaml`, `RUNBOOK.md`, `OperationalRunbookRehearsalIT`. |
| **9** | **Simple, Reliable and Accessible, for Everyone** | Predictable REST endpoint semantics, camelCase JSON payloads, RFC 9457 problem detail error messages with field-level validation errors. Clear integration guide (`INTEGRATION.md`). Browser accessibility and WCAG compliance assigned to shared CRM frontend. | `INTEGRATION.md`, `GlobalExceptionHandler`, `OpenApiIT`. |
| **10** | **Ethical, Explainable, and Sustainable** | Strict PII protection: operational log masking, AES-256-GCM encrypted audit payloads, zero PII in machine contracts. Ethical data collection: no intrusive document uploads/OCR (CPM06/CPM10). Serverless autoscaling (Aurora 0.5–16 ACU, Fargate 2–10 tasks) minimizes idle energy footprint. | `logback-spring.xml`, `AesGcmPayloadEncryptionAdapter`, `ClientEligibilityContractTest`, CloudFormation templates. |

---

## 4. Conclusion and Release Readiness

The Client Management microservice fully satisfies all mandatory NFRs (1, 2, 3, 8, 12) and adopts all optional NFRs (4, 5, 6, 7, 9, 10, 11, 13) within its architectural boundaries. All ten Digital Principles from Appendix 1 are mapped to concrete, verifiable technical decisions without artificial or rhetorical features. Local test evidence and honest cloud gaps are transparently recorded.
