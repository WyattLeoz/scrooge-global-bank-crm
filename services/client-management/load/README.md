# T30 backend load and resilience checks

## Reproducible PostgreSQL baseline

`BackendLoadIT` is an opt-in, in-process Spring MVC benchmark against a fresh PostgreSQL 18.6 Testcontainers database. It uses the real security filter chain, controllers, domain logic, JPA, Flyway schema, and local audit outbox. The current-user authorization port and the shared audit adapter are synthetic mocks. The benchmark does not include TCP, ALB, real JWT validation, User Management latency, SES, or cloud scaling. It is backend evidence, not proof of the shared frontend's five-second render requirement.

From `services/client-management`, with Docker running, execute the default workload:

```powershell
mvn test-compile failsafe:integration-test failsafe:verify '-Dit.test=BackendLoadIT' '-Dload.enabled=true'
```

Defaults: 100 distinct active agent identities, 20 synthetic clients per agent (2,000 total), 100 scheduled requests/second, 120 seconds, 100 worker threads. The read-heavy mix is 70% paginated client lists and 30% owned-client detail reads. All identities and contacts are synthetic. The test creates a unique schema container, applies all migrations, seeds records directly through JPA outside the timed interval, and destroys the container afterward. Each detail read queues local audit intent; dispatch is held during the load phase and then resumed against a fake final store to measure backlog recovery. A separate probe makes the current-user authorization port fail, expects 503, restores it, and expects 200. This does not model remote dependency latency or real AWS delivery.

For a shorter local sample, override the properties. The recorded baseline used:

```powershell
mvn test-compile failsafe:integration-test failsafe:verify '-Dit.test=BackendLoadIT' '-Dload.enabled=true' '-Dload.agents=100' '-Dload.clientsPerAgent=20' '-Dload.rps=100' '-Dload.seconds=30'
```

The test writes `target/backend-load-result.json` and prints `BACKEND_LOAD_RESULT`. It fails if any measured HTTP response differs from 200, achieved throughput is below 90% of the configured rate, or queued audit events do not drain. The percentile values are observations; the Q&A gives no mandatory backend percentile, so no project requirement is inferred from them. The recorded 30-second sample is in [`baseline-local-2026-09-19.json`](baseline-local-2026-09-19.json). A 120-second run and a real HTTP deployment run remain necessary before asserting sustained production capacity.

After the T30 fixes, `mvn clean verify` completed with 247 unit/slice tests and 100 executed PostgreSQL integration tests, zero failures or errors. The two opt-in `BackendLoadIT` methods were skipped by default; both passed when invoked with `-Dload.enabled=true` for the recorded sample.

## Transition and shutdown probes

For a deployed non-production service, use [`transition_probe.py`](transition_probe.py) while inducing one controlled event in another terminal:

```powershell
python load/transition_probe.py --url http://localhost:8080/actuator/health/readiness --seconds 90 --interval-ms 200 --output target/shutdown-probe.csv
docker stop --time 25 <client-management-container>
```

The CSV records UTC time, HTTP status (`0` means no HTTP response), and latency. Record the time of the stop command, final successful response, process exit, restart, and first successful readiness response. For a protected business route, set `LOAD_BEARER_TOKEN` in the local environment; the script never writes it to the CSV. Run a User Management outage drill against a non-production deployment and record the 503 interval and recovery; the opt-in integration probe only proves fail-closed mapping with a mock. Use the [runbook](../docs/RUNBOOK.md) for outbox redrive, ECS rollback, and Aurora failover procedures. Collect CloudWatch/ALB/ECS/Aurora metrics from actual cloud drills before claiming scale or failover evidence.

## Result interpretation and limits

Record each run with [`result-template.md`](result-template.md). Include exact hardware, JVM, DB, pool size, service replica count, request mix, dataset size, ramp-up, duration, throughput, p50/p90/p99/max, response codes, CPU/memory, Hikari active/pending connections, outbox backlog and recovery time, dependency failure windows, graceful shutdown loss/recovery window, and scale/failover events. Mark unexercised fields explicitly. The local sample reached all 10 Hikari connections at least once; this is a saturation signal to investigate under a longer or networked run, not evidence of Aurora or ECS capacity. The workload assumption of 1,000 agents per month describes population growth, not simultaneous active sessions; the benchmark uses the 100 concurrent-agent assumption.
