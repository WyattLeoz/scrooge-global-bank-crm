# Backend load run record

- Date/time UTC:
- Operator and environment (local, non-production, cloud):
- Git revision, Java, PostgreSQL, runner CPU/RAM, service replicas, Hikari pool:
- Measurement boundary and synthetic or real dependencies:
- Agent identities, clients per agent, setup/cleanup method:
- Endpoint mix, target requests/second, ramp-up, measured duration:
- Total requests, achieved requests/second, HTTP status counts, timeouts:
- Latency p50/p90/p99/max by endpoint and overall:
- CPU, memory, Hikari active/pending, database connection saturation:
- Audit/email backlog before load, peak, after load, and after recovery; recovery duration:
- Dependency failure injection, 503 interval, recovery, and any unexpected successes:
- Graceful shutdown signal time, last success, process exit, restart, first readiness, lost requests:
- ECS scale events, Aurora capacity changes, ALB target health, failover events (or **not exercised**):
- Criteria: zero unexpected HTTP errors; achieved rate at least 90% of target; queued local audit events drain. Record percentile observations separately because no mandatory backend percentile was supplied.
- Pass/fail and exact unmet criterion:
- Gaps and follow-up owner:

Never paste bearer tokens, production client data, raw profile payloads, or secrets into this record.
