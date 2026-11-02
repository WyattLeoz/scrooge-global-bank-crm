# Client Management

One Java/Spring Boot application owns clients, bank accounts and imported read-only transactions. It uses service-owned PostgreSQL persistence, User Management authorization and durable audit delivery. Transactions are imported from the bank's CSV files (an S3 bucket in dev, a local directory otherwise) by the headless importer from the same image; the synthetic bank that writes them is a separate process.

See the [service documentation](../../docs/services/client-management/README.md) for architecture, setup, contracts and checks.
