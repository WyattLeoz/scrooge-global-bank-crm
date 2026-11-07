# Client Management: setup

Working directory for component commands and source paths: `services/client-management/`, unless stated otherwise.

## Running locally

Requires Java 25, Maven 3.9+, and PostgreSQL 18 (18.6). The ECS task definition injects production secrets from Secrets Manager at task launch; the local profile contains synthetic local-only credentials.

The local profile imports the ignored `.env` file. Copy `.env.example` to `.env`, then configure the PostgreSQL connection, host port, application port, timeouts, deployment region, Cognito issuer, JWKS URI, allowed frontend app-client ID, User Management base/token URLs and machine client credentials, the bank file directory and source system, payload-encryption key ID and key, NRIC/FIN index key (`CRM_NRIC_INDEX_KEY`: Base64 of 32 random bytes, separate from the encryption key), and trusted legal-entity ID there. Compose reads the same `.env` automatically, so the database container and application share credentials without tracked secrets. `DB_URL` must use the same host port as `DB_HOST_PORT`. The committed example contains synthetic values only; production secrets must come from the deployment secret mechanism rather than an `.env` file.

```powershell
docker compose up -d postgres
mvn spring-boot:run '-Dspring-boot.run.profiles=local'
mvn verify
```

The API base path is `/api/v1`.

With the local profile running, interactive documentation is available at `http://localhost:<SERVER_PORT>/swagger-ui.html`. The complete JSON and YAML contracts are at `/v3/api-docs` and `/v3/api-docs.yaml`; grouped contracts are at `/v3/api-docs/public` and `/v3/api-docs/internal`. Documentation endpoints are disabled in the default and production profiles, and there they need a token like any other path. Only `/actuator/health` and its probes answer anonymously.

### Importing bank files locally

The importer reads `inbound/` under `CRM_BANK_FILES_DIRECTORY` (the local profile's `.env.example` uses `target/local-bank-files`). Create the folder, drop a CSV v1 file in, and run the importer once:

```sh
mkdir -p target/local-bank-files/inbound
cp demo/transaction-scenarios/07-empty.csv target/local-bank-files/inbound/
```

The local console's `POST /local-validation/v1/import-runs` runs one import with the `local-console` profile, which defaults the folder to `target/local-bank-files`. `bash bootstrap-transactions.sh` imports the 12 demo transactions into an existing local account without any of this; see [transaction scenarios](transaction-scenarios.md). Files the importer has finished with are under `processed/` or `failed/`, the latter with a `.result.json` saying why.

### Onboarding link URL

The emailed upload link is `CRM_ONBOARDING_PORTAL_URL` plus `?token=…`. With `CRM_ONBOARDING_PROVIDER=aws`, the default and what dev sets, the service refuses to start unless that URL is set, uses `https`, and names a real host: not `localhost`, a `*.localhost` name, or a loopback or unspecified address (`127.0.0.0/8`, `::1`, `0.0.0.0`). Dev sets it to `https://<CloudFront domain>/onboard/verify` in `terraform/environments/dev/services.tf`. The `local` and `local-console` profiles (and the tests) select the `local` provider, which defaults the URL to `http://localhost:5173/onboard/verify`.

### Shared development dependency transport

Dev sets `CRM_USER_MANAGEMENT_TIMEOUT=1s`; `UserManagementProperties` accepts 1 ms to 5 s, and a value outside that stops Client Management from starting, which rolls the ECS deployment back. At 250 ms, a deployed burst of 100 Agents (7 November 2026) timed out 144 checks within two seconds and opened the breaker, while User Management answered all but two of them within 250 ms: the time went in Client Management and on the way, not in the check. Dev also gives Client Management and User Management 1 vCPU and 2 GiB (other services keep 0.5 vCPU and 1 GiB) and a database pool of 20 with 5 idle; the reader pool copies the writer's size. Transaction reads take one connection at a time: the lookups, the page and the read audit (which commits on its own) each borrow a connection and return it. They used to hold a writer transaction around the audit's own, so in the same burst every connection was held by a request waiting for a second one, and reads failed with `500` (`CannotCreateTransactionException`). `TransactionReadSingleConnectionIT` runs every transaction route, granted and denied, on a one-connection pool.

The `aws` profile explicitly permits `http://user-management.crm.local:8080` as the User Management
private HTTP base URL through `crm.user-management.allowed-private-http-base-url`. This temporary
shared-dev connection is not encrypted. Other profiles retain HTTPS or loopback HTTP validation;
local developers can use `http://127.0.0.1:8081`. URL credentials, query strings, fragments, and
non-root paths remain invalid even with the explicit allowance.

### Startup warm-up

After the port opens and before the service reports ready, `AuthorizationWarmUp` takes the authorization path through its first-use setup: it fetches Cognito's signing keys, sends User Management 20 checks for a subject no user has (which also fetches and caches the machine token; User Management refuses them and writes nothing), and sends itself 20 requests that are refused with 401. It takes about half a second, failures only log, and the User Management breaker is reset afterwards. Without it, a burst arriving first on a new task made every request fetch its own machine token and pushed checks past the 250 ms timeout (see [Authorization burst](testing.md#authorization-burst-through-user-management)). `CRM_USER_MANAGEMENT_WARM_UP=false` turns it off; the `test` profile does.

Some AWS-profile configuration still names a legacy Account Management endpoint. Account behaviour belongs to this service; that legacy configuration is not a separately supported workload.

## Container build and runtime operations

The service provides a reproducible, non-root multi-stage Dockerfile optimized for AWS ECS Fargate and local containerized deployment:

- **Build Image**:
  ```powershell
  mvn package -DskipTests
  docker build -t scrooge/client-management:latest .
  ```
- **Local Compose Execution**:
  ```powershell
  docker compose up -d
  ```
- **Runtime Health Probes**:
  - **Liveness** (`GET /actuator/health/liveness`): Monitors process health without dependency cascading. Returns `200 OK` (`{"status":"UP"}`) when the process is alive.
  - **Readiness** (`GET /actuator/health/readiness`): Monitors service and database readiness. Returns `200 OK` (`{"status":"UP"}`) when PostgreSQL connectivity is verified; returns `503 Service Unavailable` (`{"status":"DOWN"}`) if the database is unreachable.
  - Public probe endpoints enforce `show-details: never` to prevent sensitive internal connection or stack trace leakage.
- **Load balancer HTTPS**: with `CRM_ALB_TLS_PORT` set (8443 on dev), the image's `docker/alb-tls.sh` makes a self-signed certificate at start and the service also listens for HTTPS there. It stays off locally.
- **Graceful Shutdown**:
  Containers handle `SIGTERM` with graceful connection draining up to `SERVER_SHUTDOWN_TIMEOUT` (default `20s`).
