# Client Management Operational Runbook: Backup, Restore, Failover, and Recovery

## 1. Operational Overview & Architecture

The **Client Management microservice** is deployed in a dedicated, isolated stack per legal entity (e.g. `sg`, `hk`, `ch`) and environment (`prod`, `staging`, `dev`). It adheres to a decoupled architecture separating stateless compute/networking from durable data storage:

- **Ingress Tier**: Multi-AZ Application Load Balancer (ALB) terminating TLS 1.3/1.2 (`ELBSecurityPolicy-TLS13-1-2-2021-06`) on port 443 with automatic HTTP port 80 redirect. Routes traffic to private ECS Fargate tasks on port 8080 via Target Group health checks pointing to `/actuator/health/readiness`.
- **Compute Tier**: Private multi-AZ ECS Fargate tasks (`1 vCPU / 2 GB RAM`, `AssignPublicIp: DISABLED`) autoscaling between 2 and 10 tasks tracking 70% CPU and memory utilization. Zero public ingress.
- **Data Tier**: Multi-AZ Amazon Aurora Serverless v2 PostgreSQL (0.5–16.0 ACUs) with dedicated customer-managed KMS encryption, 30-day continuous Point-In-Time Recovery (PITR) backups, and deletion protection.
- **Audit & Email Tier**: Append-only transactional outbox tables in PostgreSQL (`audit_outbox`, `email_outbox`) with asynchronous dispatchers delivering to User Management's shared audit API and Amazon SES v2 with exponential backoff and dead-letter queueing.

### Application and Management Endpoints
- **Business APIs**: `/api/v1/**` (agent-facing). Guarded by OAuth 2.0 access token with scope `client-management/clients.read` or `client-management/clients.write` and live User Management authorization.
- **Service-to-Service APIs**: `/internal/v1/**` (Account Management integration). Guarded by machine OAuth 2.0 client-credentials token with scope `client-management/internal.access`.
- **Operational Health**:
  - `/actuator/health/liveness`: Process vitality probe (checks JVM state; shows no components or details).
  - `/actuator/health/readiness`: Service routing probe (validates JVM readiness and active PostgreSQL connectivity; returns `200 UP` when ready, `503 DOWN` when database connectivity fails).
- **Operational Metrics**: `/actuator/metrics`, `/actuator/metrics/**`, and `/actuator/prometheus` (internal scraping only).
- **API Documentation**: Swagger UI (`/swagger-ui.html`) and OpenAPI 3.1 JSON/YAML (`/v3/api-docs`, `/v3/api-docs.yaml`) are enabled in `local` and `test` profiles, and disabled by default in `prod`.

---

## 2. Target Recovery Objectives (RTO & RPO)

| Failure Scenario | Recovery Mechanism | Proposed RTO | Proposed RPO |
|---|---|---|---|
| **Individual Task Crash** | ECS Fargate auto-replacement + ALB health draining | < 1 minute | 0 (stateless compute) |
| **Multi-AZ Aurora DB Failover** | Aurora automatic promotion of Tier 1 standby reader | < 30 seconds | <= 1 second (synchronous replication) |
| **Full DB Corruption / Disaster Recovery** | Aurora Point-In-Time Restore (PITR) to isolated cluster | < 30 minutes | <= 1 second (continuous WAL stream to S3) |
| **Outbox Dead-Letter Failure** | Programmatic or SQL outbox redrive workflow | < 5 minutes | 0 (durable append-only local intent in PostgreSQL) |
| **Failed Service Rollout** | ECS Deployment Circuit Breaker automatic rollback | < 2 minutes | 0 (traffic rolled back to prior stable revision) |
| **Application Credential Rotation** | HikariCP pool connection recycling (`max-lifetime: 15m`) | 0 downtime | 0 (no transaction loss) |

---

## 3. Operational Prerequisites & Tooling

1. **Required CLI Tools**:
   - `aws-cli` v2 (`>= 2.15.0`) configured with AWS IAM administrator or operations role credentials.
   - `psql` (PostgreSQL client `>= 18.0`) with SSL/TLS support (`sslmode=require`).
   - `jq` (`>= 1.6`) for JSON response parsing.
   - `curl` for HTTP endpoint verification.

2. **Required IAM Permissions**:
   - `rds:DescribeDBClusters`, `rds:RestoreDBClusterToPointInTime`, `rds:CreateDBInstance`, `rds:FailoverDBCluster`, `rds:DeleteDBCluster`, `rds:DeleteDBInstance`.
   - `ecs:DescribeServices`, `ecs:UpdateService`, `ecs:ListTaskDefinitions`.
   - `secretsmanager:GetSecretValue`, `secretsmanager:PutSecretValue`.
   - `cloudwatch:DescribeAlarms`, `cloudwatch:GetMetricData`.
   - `logs:FilterLogEvents`.

3. **VPC & Connectivity**:
   - Access to database port 5432 requires AWS Systems Manager (SSM) Session Manager through an authorized bastion host or an internal administrative runner in the VPC. Direct public database ingress is strictly blocked by `DatabaseSecurityGroup`.

---

## 4. Runbook Procedures

### Procedure 1: Continuous Backup Verification & Isolated Point-In-Time Recovery (PITR)

Aurora Serverless v2 PostgreSQL continuously archives transaction write-ahead logs (WAL) to Amazon S3, providing 30 days of continuous point-in-time recovery to any second within the retention window.

#### Step 1: Verify Continuous Backup Window
Check the earliest and latest restorable times for the legal-entity database cluster:
```bash
aws rds describe-db-clusters \
  --db-cluster-identifier "crm-${LegalEntityId}-${Environment}-aurora-cluster" \
  --query 'DBClusters[0].[EarliestRestorableTime,LatestRestorableTime,Status]' \
  --output table
```
*Expected Observation*: `Status` is `available`; `LatestRestorableTime` is within 5 minutes of current UTC time.

#### Step 2: Restore Cluster to an Isolated Recovery Target
Restore the cluster to a specific timestamp (e.g., immediately prior to an incident or data corruption) into an isolated recovery cluster. This does **not** affect the running production cluster:
```bash
RESTORE_TIME="2026-09-19T10:00:00Z"
TARGET_CLUSTER="crm-${LegalEntityId}-${Environment}-isolated-recovery"

aws rds restore-db-cluster-to-point-in-time \
  --source-db-cluster-identifier "crm-${LegalEntityId}-${Environment}-aurora-cluster" \
  --target-db-cluster-identifier "${TARGET_CLUSTER}" \
  --restore-to-time "${RESTORE_TIME}" \
  --db-subnet-group-name "crm-${LegalEntityId}-${Environment}-isolated-dbsubnets" \
  --vpc-security-group-ids "${IsolatedDbSecurityGroupId}" \
  --kms-key-id "${KmsKeyArn}" \
  --serverless-v2-scaling-configuration MinCapacity=0.5,MaxCapacity=2.0
```

#### Step 3: Create an Isolated Database Instance in the Restored Cluster
```bash
aws rds create-db-instance \
  --db-instance-identifier "${TARGET_CLUSTER}-instance-1" \
  --db-cluster-identifier "${TARGET_CLUSTER}" \
  --engine aurora-postgresql \
  --db-instance-class db.serverless
```
Wait for the instance to become `available`:
```bash
aws rds wait db-instance-available --db-instance-identifier "${TARGET_CLUSTER}-instance-1"
```

#### Step 4: Verify Data Integrity and Row Counts in the Isolated Target
Connect via `psql` to the isolated cluster endpoint to verify table schema, latest transactions, and record counts:
```sql
-- Read-only verification queries on the isolated instance
SELECT count(*) AS client_count FROM client;
SELECT count(*) AS audit_event_count FROM audit_event;
SELECT count(*) AS email_event_count FROM email_event;
SELECT count(*) AS reservation_count FROM client_lifecycle_reservation;

-- Confirm point-in-time boundary: No transactions past RESTORE_TIME
SELECT max(created_at) AS latest_audit_timestamp FROM audit_event;
```

#### Step 5: Teardown Isolated Recovery Resources Post-Verification
Once data verification or forensic export is complete, terminate the temporary recovery resources:
```bash
aws rds delete-db-instance \
  --db-instance-identifier "${TARGET_CLUSTER}-instance-1" \
  --skip-final-snapshot

aws rds delete-db-cluster \
  --db-cluster-identifier "${TARGET_CLUSTER}" \
  --skip-final-snapshot
```

---

### Procedure 2: Multi-AZ Aurora Database Failover Handling & Connection Resiliency

The Aurora cluster is provisioned across 2+ Availability Zones with a primary writer instance in AZ 1 and a Tier 1 standby reader instance in AZ 2.

#### Step 1: Initiate Database Failover Drill
Trigger a manual failover to test high availability:
```bash
aws rds failover-db-cluster \
  --db-cluster-identifier "crm-${LegalEntityId}-${Environment}-aurora-cluster"
```

#### Step 2: Observe Automated Failover & DNS CNAME Switch
- Aurora automatically promotes the Tier 1 reader in AZ 2 to primary writer in **under 30 seconds**.
- The cluster endpoint DNS CNAME switches automatically to point to the newly promoted writer instance.

#### Step 3: Application Connection Pool Behavior & Recovery
- Active connections to the old writer are closed by PostgreSQL.
- Spring Boot's HikariCP connection pool catches socket/closed connection errors, marks stale connections as broken, and evicts them from the pool (`validation-timeout: 250ms`).
- HikariCP transparently establishes fresh connections to the cluster endpoint, now resolving to the promoted writer.
- In-flight HTTP requests encountering connection drops during the sub-30s switch return `503 Service Unavailable` or trigger client retries.
- ALB Target Group routing: Container `/actuator/health/readiness` fails momentarily while connections reconnect, directing traffic away from tasks with stale pools until connections are re-established, without terminating tasks (liveness probe remains UP).

#### Step 4: Verify Health Recovery
```bash
# Query the ALB readiness probe status
curl -i -s "https://${AlbDnsName}/actuator/health/readiness"
```
*Expected Observation*: HTTP `200 OK`, JSON `{"status":"UP"}`.

---

### Procedure 3: Application ECS Service Rolling Update & Circuit Breaker Rollback

Deployments use ECS rolling updates (`MinimumHealthyPercent: 100`, `MaximumPercent: 200`) and the ECS Deployment Circuit Breaker with automatic rollback.

#### Step 1: Automated Rollback on Unhealthy Deployment
- When a new task definition is deployed, ECS launches new tasks and registers them with the ALB Target Group.
- ALB initiates readiness health checks (`/actuator/health/readiness` on port 8080).
- If new tasks fail health checks (e.g. invalid configuration, database connection failure, or fatal crash) for the configured thresholds, the `DeploymentCircuitBreaker` triggers:
  - ECS automatically halts the rollout.
  - ECS drains and terminates the failing tasks.
  - ECS rolls back the service to the previous stable task definition revision.
  - Zero downtime is experienced by end users.

#### Step 2: Manual Emergency Rollback
If an operational defect is discovered after a successful rollout, trigger an immediate manual rollback to the prior known good task revision:
```bash
# List task definition revisions
aws ecs list-task-definitions \
  --family-prefix "crm-${LegalEntityId}-${Environment}-client-management" \
  --sort DESC \
  --query 'taskDefinitionArns[0:3]'

# Rollback to the previous stable revision (e.g. revision 5)
PREVIOUS_REVISION=5
aws ecs update-service \
  --cluster "crm-${LegalEntityId}-${Environment}-ecs-cluster" \
  --service "crm-${LegalEntityId}-${Environment}-client-mgmt" \
  --task-definition "crm-${LegalEntityId}-${Environment}-client-management:${PREVIOUS_REVISION}" \
  --force-new-deployment
```

#### Step 3: Connection Draining & Graceful Termination
- The ALB Target Group `deregistration_delay.timeout_seconds` is configured to `20` seconds.
- This exactly matches the container's Spring Boot `SERVER_SHUTDOWN_TIMEOUT` (`20s`).
- In-flight requests are allowed up to 20 seconds to complete gracefully before the SIGKILL signal is sent.

---

### Procedure 4: Outbox Dead-Letter Replay & Redrive (Audit & Email Outboxes)

Audit and email events are atomically committed into PostgreSQL outbox tables in the same transaction as business data mutations. Dispatchers poll pending records using `FOR UPDATE SKIP LOCKED`.

If downstream services (User Management's shared audit API or Amazon SES v2) experience persistent outages, events retry 3 times with exponential backoff (`1s`, `2s`, `4s`). An audit `409` (integrity conflict) or other `4xx` rejection skips the retries. Upon exhausting 3 attempts, or on such a rejection, the record transitions to `delivery_state = 'FAILED'` (dead-letter state), triggering CloudWatch alarms:
- `AuditOutboxDeadLetterAlarm`: Dead-letter audit events >= 1 within 1 minute.
- `EmailOutboxDeadLetterAlarm`: Dead-letter email events >= 1 within 1 minute.

#### Step 1: Inspect Dead-Letter Records
Connect via `psql` to inspect failed events:
```sql
-- Inspect failed audit outbox events
SELECT o.event_id, e.legal_entity_id, e.action, e.client_id, o.attempt_count, o.last_attempt_at
FROM audit_outbox o
JOIN audit_event e ON e.event_id = o.event_id
WHERE o.delivery_state = 'FAILED'
ORDER BY o.last_attempt_at DESC;

-- Inspect failed email outbox events
SELECT o.event_id, e.legal_entity_id, e.event_type, e.client_id, o.attempt_count, o.last_attempt_at
FROM email_outbox o
JOIN email_event e ON e.event_id = o.event_id
WHERE o.delivery_state = 'FAILED'
ORDER BY o.last_attempt_at DESC;
```

#### Step 2: Resolve Downstream Dependency
Verify that User Management audit ingestion (its health, and the `user-management-audit` machine credentials and scopes) or Amazon SES quotas/credentials are restored before triggering redrive. The `AUDIT ALERT` log line names the failure category. Never redrive an `INTEGRITY_CONFLICT` without first confirming why the owner holds different content for that event ID.

#### Step 3: Execute Redrive Operation

##### Option A: SQL Operational Redrive (Immediate Batch Replay)
Reset dead-letter events to `PENDING` state with reset attempt counts. The current outbox schema has no persisted `failure_reason`; consult safe operational logs by event ID for the failure cause.
```sql
-- Redrive failed audit outbox events for a legal entity
UPDATE audit_outbox
SET delivery_state = 'PENDING',
    attempt_count = 0,
    available_at = CURRENT_TIMESTAMP
WHERE delivery_state = 'FAILED'
  AND event_id IN (SELECT event_id FROM audit_event WHERE legal_entity_id = 'SG-EXAMPLE-BANK');

-- Redrive failed email outbox events for a legal entity
UPDATE email_outbox
SET delivery_state = 'PENDING',
    attempt_count = 0,
    available_at = CURRENT_TIMESTAMP
WHERE delivery_state = 'FAILED'
  AND event_id IN (SELECT event_id FROM email_event WHERE legal_entity_id = 'SG-EXAMPLE-BANK');
```

##### Option B: Programmatic Redrive via Dispatcher Service
Authorized operational tasks or administrative runners can invoke:
```java
// Single event redrive
auditOutboxDispatcher.redriveAuditEvent(eventId);
emailOutboxDispatcher.redriveEmail(eventId);

// Bulk redrive (e.g. up to 100 events)
int redrivenAudit = auditOutboxDispatcher.redriveFailedAuditEvents();
int redrivenEmails = emailOutboxDispatcher.redriveFailedEmailEvents();
```

#### Step 4: Verify Redrive Completion & Alarm Clearance
- The scheduled dispatchers pick up the `PENDING` events on their next run (within 5 seconds).
- `delivery_state` transitions to `DELIVERED`, and `delivered_at` is set.
- CloudWatch dead-letter alarm returns to `OK`.

---

### Procedure 5: Expired & Stuck Lifecycle Reservation Reconciliation

The distributed lease-based Lifecycle Reservation Protocol prevents race conditions between Account Management creating bank accounts and Client Management soft-deleting clients.

#### Lease Expiry Mechanics
- When Account Management calls `POST /internal/v1/client-lifecycle-reservations`, a reservation is created in `ACQUIRED` status with a 30-second lease (`expires_at = now() + 30s`).
- If Account Management crashes or fails to call `/commit` or `/release`, the lease naturally expires.
- `ClientReservationService.hasActiveReservations(clientId)` evaluates `status IN ('ACQUIRED', 'COMMITTED') AND expires_at > now()`. Expired reservations are automatically ignored by domain logic and **do not block client soft-deletion**.

#### Proactive Maintenance: Expired Reservation Sweep
Run a maintenance sweep to transition expired rows from `ACQUIRED` to `EXPIRED` for audit clarity and index compactness:
```sql
-- Sweep expired reservations
UPDATE client_lifecycle_reservation
SET status = 'EXPIRED',
    record_version = record_version + 1
WHERE status = 'ACQUIRED'
  AND expires_at < CURRENT_TIMESTAMP;
```

#### Resolving Stuck COMMITTED Reservations
A reservation in `COMMITTED` status indicates that Account Management opened a bank account. A `COMMITTED` reservation legitimately blocks client soft-deletion until the owning agent closes/soft-deletes all associated accounts.

If an operator investigates and verifies that the account was deleted in Account Management, but the network call to release the reservation was lost:
```sql
-- Verify account status in Account Management FIRST, then manually release:
UPDATE client_lifecycle_reservation
SET status = 'RELEASED',
    record_version = record_version + 1
WHERE reservation_id = '<reservation-uuid>'
  AND status = 'COMMITTED';
```

---

### Procedure 6: Application Credential Rotation

The application secret is injected into ECS tasks at task start. Updating Secrets Manager alone does not update already-running containers. Use the controlled bootstrap/migration task to change the database role and then perform an ECS rolling deployment.

1. Generate a new password in the approved Secrets Manager change procedure. Do not place it in a shell command, ticket, or log.
2. Update the `crm_client_app` password in PostgreSQL using the master credential through the dedicated bootstrap image, with `PGSSLMODE=require`. The bootstrap operation is idempotent and does not alter schema ownership.
3. Store the same password in the data stack's application secret version.
4. Force a rolling ECS deployment and wait for the service health check and deployment circuit breaker to report success:
   ```bash
   aws ecs update-service --cluster "crm-${LegalEntityId}-${Environment}-cluster" --service "crm-${LegalEntityId}-${Environment}-client-management" --force-new-deployment
   ```
5. Confirm all new tasks are healthy before considering the rotation complete. Existing tasks are drained by ECS; Hikari's lifetime setting is not treated as a secret-refresh mechanism.

---

### Procedure 7: Operational Incident Evidence Capture & Audit Logging

When responding to an incident, capture concrete operational evidence while ensuring zero PII, bearer tokens, or secrets leak into incident artifacts.

#### Step 1: Query Structured CloudWatch Logs by Correlation ID
Extract all log entries associated with a specific request across container tasks:
```bash
CORRELATION_ID="<correlation-id-uuid>"
LOG_GROUP="/ecs/crm-${LegalEntityId}-${Environment}-client-management"

aws logs filter-log-events \
  --log-group-name "${LOG_GROUP}" \
  --filter-pattern "{ $.correlationId = \"${CORRELATION_ID}\" }" \
  --query 'events[*].[timestamp,message]' \
  --output table > incident-correlation-${CORRELATION_ID}.log
```

#### Step 2: Capture CloudWatch Alarm State History
Record the exact timeline of alarm transitions:
```bash
aws cloudwatch describe-alarm-history \
  --alarm-name "crm-${LegalEntityId}-${Environment}-5xx-error-rate" \
  --start-date "2026-09-19T00:00:00Z" \
  --query 'AlarmHistoryItems[*].[Timestamp,HistorySummary]' \
  --output table > incident-alarm-history.txt
```

#### Step 3: Evidence Sanitization Checklist
Before attaching logs or diagnostic dumps to an incident report, verify compliance with data protection policies:
- [x] Confirm no Authorization headers or Bearer tokens (`[MASKED]`).
- [x] Confirm no database connection strings or passwords (`[MASKED]`).
- [x] Confirm no unencrypted client PII (names, NRIC, phone numbers, email addresses, or physical addresses) appears in logs.
- [x] Verify that only correlation IDs, error codes, and exception stack traces are retained.

---

## 5. Operational Rehearsal Record & Cloud Execution Audit

### Local / Non-Production Rehearsal Record
The following procedures have been exercised, verified, and rehearsed against local containerized PostgreSQL 18.6:

| Runbook Procedure | Rehearsal Verification Suite | Outcome & Observations |
|---|---|---|
| **Audit Outbox Dead-Letter Redrive** | [`OperationalRunbookRehearsalIT`](file:///c:/Users/dev/Documents/smu/Year%203%20Term%201/itsa/proj/project-folder/services/client-management/src/test/java/com/scrooge/crm/clientmanagement/integration/OperationalRunbookRehearsalIT.java) | Successfully simulated 3 failed attempts, verified transition to `FAILED`, executed redrive resetting state to `PENDING` with attempt count 0, and confirmed subsequent successful dispatch to `DELIVERED`. |
| **Email Outbox Dead-Letter Redrive** | [`OperationalRunbookRehearsalIT`](file:///c:/Users/dev/Documents/smu/Year%203%20Term%201/itsa/proj/project-folder/services/client-management/src/test/java/com/scrooge/crm/clientmanagement/integration/OperationalRunbookRehearsalIT.java) | Verified failed email outbox events transition to dead-letter state, execute redrive, decrypt recipient email addresses, and deliver to SES delivery port. |
| **Expired Reservation Reconciliation** | [`OperationalRunbookRehearsalIT`](file:///c:/Users/dev/Documents/smu/Year%203%20Term%201/itsa/proj/project-folder/services/client-management/src/test/java/com/scrooge/crm/clientmanagement/integration/OperationalRunbookRehearsalIT.java) | Created expired lease (60s in past); verified domain check `hasActiveReservations` dynamically ignores expired lease; executed SQL maintenance sweep updating status to `EXPIRED`. |
| **Readiness Health Probe Evaluation** | [`OperationalRunbookRehearsalIT`](file:///c:/Users/dev/Documents/smu/Year%203%20Term%201/itsa/proj/project-folder/services/client-management/src/test/java/com/scrooge/crm/clientmanagement/integration/OperationalRunbookRehearsalIT.java), [`HealthProbesIT`](file:///c:/Users/dev/Documents/smu/Year%203%20Term%201/itsa/proj/project-folder/services/client-management/src/test/java/com/scrooge/crm/clientmanagement/integration/HealthProbesIT.java) | Verified `/actuator/health/readiness` returns `200 UP` when database is healthy and conceals component/connection details (`show-details: never`). |
| **Transactional Independence** | [`AuditOutboxDispatcherIT`](file:///c:/Users/dev/Documents/smu/Year%203%20Term%201/itsa/proj/project-folder/services/client-management/src/test/java/com/scrooge/crm/clientmanagement/integration/AuditOutboxDispatcherIT.java) | Verified shared audit delivery failure does not roll back committed PostgreSQL business data (LCC11, LCC14). |

### Explicitly Unexecuted Cloud Operations
The following cloud procedures are documented as concrete, production-ready AWS CLI procedures above, but were **not** executed against a live AWS cloud environment due to lack of active AWS account credentials and infrastructure in this local development environment:
1. Live AWS RDS Aurora Serverless v2 Point-In-Time Restore (`aws rds restore-db-cluster-to-point-in-time`).
2. Live AWS RDS Aurora Multi-AZ failover drill (`aws rds failover-db-cluster`).
3. Live AWS ECS Fargate deployment circuit breaker rollback (`aws ecs update-service`).
4. Live AWS Secrets Manager secret rotation (`aws secretsmanager put-secret-value`).
