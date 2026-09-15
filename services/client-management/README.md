# Client Management service

Requires Java 25, Maven 3.9+, and PostgreSQL 17. Production secrets are supplied through the later Secrets Manager adapter; the local profile contains synthetic local-only database credentials.

```powershell
docker compose up -d postgres
mvn spring-boot:run -Dspring-boot.run.profiles=local
mvn verify
```

The API base path is `/api/v1`; business endpoints begin in Phase 2.

