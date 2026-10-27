# Client Management

One Java/Spring Boot application owns clients, bank accounts and imported read-only transactions. It uses service-owned PostgreSQL persistence, User Management authorization and durable audit delivery; the external transaction simulator is a separate process.

See the [service documentation](../../docs/services/client-management/README.md) for architecture, setup, contracts and checks.
