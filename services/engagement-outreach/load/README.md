# Load and stress evidence (QA-P1, QA-P2)

`OutreachLoadIT` is opt-in and skipped by default. It is modelled on client-management's
`BackendLoadIT`. Run it from `services/engagement-outreach` with Docker running.

```sh
# Load run: 30 s warm-up, 120 s at 100 req/s, then 120 s more with the nightly job started at 30 s.
./mvnw test-compile failsafe:integration-test failsafe:verify -Dit.test=OutreachLoadIT -Dload.enabled=true

# Stress run: 100 -> 400 req/s in steps of 50, 30 s each.
./mvnw test-compile failsafe:integration-test failsafe:verify -Dit.test=OutreachLoadIT -Dload.enabled=true -Dload.mode=stress
```

- **Results.** The test writes `target/outreach-load-result.json` (or `-stress-`) and prints
  each phase as it ends (`OUTREACH_LOAD_PHASE`).
- **Run time.** Loading the data set takes about 3½ minutes, outside the measured window.
- **Data set.** The first run generates `target/outreach-load-100x50.json` with
  `seed-tools/generate_seed.py --load 100 50`. If `python3` is not on PATH, set
  `-Dload.python=python`.

## What is measured

- **Inside the boundary:**
  - Spring MVC (MockMvc, in process) through the real security filters, including RS256
    token validation;
  - the controllers, domain, JPA and the pinned PostgreSQL 17.7 Testcontainer;
  - the outbox drained afterwards through the real dispatcher.
- **Stubbed:** User Management (every request) and Client Management (every write) are
  stubbed at their ports with 20 ms latency.
- **Not measured:** TCP, ALB, Cognito, AWS, or the frontend.
- **Data:**
  - the seed generator's own model scaled to 100 agents × 50 clients, with 18 months of
    history;
  - 5,000 clients, 5 campaigns, 31,117 attempts. The spec's "~40k" was an estimate, and the
    generator's rules produced this many.
- **Mix:**
  - reads: 45% Today queue, 20% campaign queue, 15% profile, 10% history;
  - writes: 10% log attempt.
  - Writes are inbound branch visits, which every open client accepts at any hour. Each runs
    the full write path: lock, idempotency, engagement, memberships, events.
  - Writes go round-robin over the agents, so nobody exceeds the 30/min rate limit.
- **Latency** is measured from when each request was **due**, so time spent queueing counts.
- **Workers:** 200, the same as Tomcat's default thread limit.
- **Errors:** any status other than 200 (reads) or 201 (writes).
- **Saturation signals**, sampled every 200 ms:
  - Hikari active and pending connections;
  - process and system CPU;
  - sessions waiting on locks, read from `pg_stat_activity` on a connection outside the pool.
- **Pass/fail:**
  - The test fails only if the run itself is unsound: errors, the nightly job not running,
    or the outbox not draining.
  - QA-P1/P2 are recorded as met or not met in `verdicts`. The targets are never changed to
    fit a result.

## Recorded runs

- [`baseline-local-2026-10-13.json`](baseline-local-2026-10-13.json) — load run (QA-P1, QA-P2)
- [`stress-local-2026-10-13.json`](stress-local-2026-10-13.json) — the spec's stress ramp, 100 → 400 req/s
- [`stress-extended-local-2026-10-13.json`](stress-extended-local-2026-10-13.json) — the ramp continued
  past 400 req/s to find the knee
- [`run-record-2026-10-13.md`](run-record-2026-10-13.md) — the run record, in client-management's
  `result-template.md` fields
