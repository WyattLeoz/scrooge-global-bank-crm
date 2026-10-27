# Client Request Case Management: setup

Working directory for component commands and source paths: `services/client-request-case-management/`, unless stated otherwise.

## Run locally

With Docker (Postgres and the API, one command):

```bash
CRM_CLIENT_MANAGEMENT_BASE_URL=http://host.docker.internal:8080 docker compose up --build
```

The example targets Client Management on host port 8080; adjust it to match your running service. Compose otherwise defaults to host port 8082. On Linux, ensure `host.docker.internal` resolves to the host or use your configured host address.

Stop with `docker compose down`; preserve the database volume unless a destructive reset is intentionally approved. The API is on port 8085, Postgres on 5433. Swagger UI is at `/swagger-ui.html`.

Without Docker for the API itself (needs Java 25 and the database above running):

```sh
mvn spring-boot:run "-Dspring-boot.run.profiles=local"
```
