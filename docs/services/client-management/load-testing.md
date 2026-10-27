# Backend load and resilience checks

The [load tools](../../../services/client-management/load) measure local backend behaviour and provide a separate HTTP transition probe. Run commands from `services/client-management/`.

## Local benchmark

With Java 25 and Docker running:

```powershell
mvn test-compile failsafe:integration-test failsafe:verify '-Dit.test=BackendLoadIT' '-Dload.enabled=true'
```

`BackendLoadIT` is an opt-in in-process Spring MVC benchmark against a disposable PostgreSQL Testcontainers database. It exercises controllers, domain logic, persistence, migrations and the local audit outbox. Authorization and final shared-audit adapters are synthetic; this does not include real JWT validation, remote User Management, ALB/TCP latency, SES or cloud scaling.

The test's `load.*` properties control agent count, clients per agent, request rate and duration; inspect [the test implementation](../../../services/client-management/src/test/java/com/scrooge/crm/clientmanagement/integration/BackendLoadIT.java) for defaults and thresholds. Results are written to `target/backend-load-result.json`. Historical baseline files remain with the fixtures and are not a fresh run.

## HTTP transition probe

Use [transition_probe.py](../../../services/client-management/load/transition_probe.py) against an explicitly selected non-production endpoint during an approved restart/outage drill:

```powershell
python load/transition_probe.py --url http://localhost:8080/actuator/health/readiness --seconds 90 --interval-ms 200 --output target/shutdown-probe.csv
```

The CSV records UTC time, status and latency. For protected routes the tool accepts `LOAD_BEARER_TOKEN` through the environment; do not put tokens in commands or reports. Disrupting a shared environment requires separate approval.

## Record and interpret results

Record revision, hardware/runtime, database, pool/replica settings, synthetic dataset, workload, duration, throughput, latency percentiles, response counts, resource utilisation, audit backlog and recovery. Identify every mock and unexercised dependency. A local benchmark does not establish deployed throughput, frontend render time, real audit delivery or failover capability.

See [shared audit operations](../user-management/audit.md) and [release recovery](../../cloud/operations.md#failed-deployments) for operational boundaries.
