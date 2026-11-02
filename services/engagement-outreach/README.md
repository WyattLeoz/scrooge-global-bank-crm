# Engagement & Outreach

Spring Boot service for an Agent's contact attempts, callbacks and callback queue. It keeps no copy of client facts: Client Management decides, per request, whether the caller may read or record outreach for a client. User Management authorizes every request, and audit metadata leaves through a durable event outbox to the centralized audit pipeline.

See the [service documentation](../../docs/services/engagement-outreach/README.md) for architecture, setup, contracts and checks.
