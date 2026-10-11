# Document Verification

Independent service for analysing identity-document images. Analysis provides OCR and tampering evidence for a human reviewer; it does not approve a client, prove authenticity, or change the existing Client Management verification state.

## Boundaries

- Java API: authenticates callers, checks current access, accepts original JPEG/PNG bytes, persists jobs, runs OCR and requests model inference.
- Python model container: loads a supplied, pinned CueNet artifact and implements SageMaker `/ping` and `/invocations`.
- API contracts are under `openapi/`. Integration and rollout requirements are in [INTEGRATION.md](INTEGRATION.md).
- Terraform provisioning, frontend integration, other service changes and live AWS verification are separate rollout steps.

No document layout or issuing jurisdiction is assumed. Unrecognised fields remain missing; OCR text is still available for review.

## Third-party use

Read [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) before preparing or distributing model artifacts. The upstream package includes multiple licenses; its entire code and checkpoint must not be described as MIT licensed. Model weights are external, never committed here.

## Build and local use

Requires Java 25, Python 3.11 for the model, and a PostgreSQL database. Builds do not create AWS resources. From this directory:

```sh
./mvnw -DskipTests package
docker build -t document-verification-api:local .
```

The Java API was compiled and packaged successfully with this command. It skips tests. The separate model image command is in model-inference/README.md. Image publishing/CI integration is deferred with deployment.

Local simulated workflow (set secrets in your shell or secret manager; never commit them):

```sh
export DOCUMENT_DB_PASSWORD='your-local-database-password'
export DOCUMENT_DEV_PASSWORD='your-local-reviewer-password'
SPRING_PROFILES_ACTIVE=dev java -jar target/document-verification.jar
```

The existing local PostgreSQL database must match DOCUMENT_DB_URL/USER (defaults: localhost:5432/document_verification, user document_verification). Flyway creates only this service's tables. `dev` binds to loopback and uses local files, Basic authentication and explicit simulated OCR/model outputs; it calls no AWS services. The local password must contain at least 12 characters. Do not deploy the dev profile.

```sh
curl --fail --user "local-reviewer:$DOCUMENT_DEV_PASSWORD" \
  -H 'Idempotency-Key: sample-upload-1' \
  -F 'file=@sample.png;type=image/png' \
  http://localhost:8080/api/v1/clients/00000000-0000-0000-0000-000000000002/document-analyses
```

Poll the returned Location with the same credentials. Fetch `/mask` under that job URL after tampering evidence is available. Responses containing `simulated=true` are fixtures, not document analysis.

## AWS tester profile

For real AWS analysis without User Management, Client Management or Cognito, use the explicit `tester` profile. Copy the reusable [tester.env.example](tester.env.example) template and follow [TESTER.md](TESTER.md) for repeatable start, upload, poll and mask commands. PostgreSQL, S3, Textract and a real SageMaker model endpoint are still required.

## Production configuration

Production is the default profile. Outside tester mode, all settings below are mandatory and come from deployment/secret configuration:

| Settings | Purpose |
| --- | --- |
| DOCUMENT_DB_URL / DOCUMENT_DB_USER / DOCUMENT_DB_PASSWORD | Dedicated PostgreSQL schema/database credentials |
| AWS_REGION / DOCUMENT_BUCKET | Private original and mask storage, OCR and inference region |
| DOCUMENT_MODEL_ENDPOINT | Existing SageMaker endpoint name |
| DOCUMENT_EXPECTED_MODEL_VERSION / DOCUMENT_EXPECTED_CHECKPOINT_SHA256 | Reject wrong artifacts; SHA is for the converted weights.pt in manifest |
| DOCUMENT_JWT_ISSUER / DOCUMENT_JWT_CLIENT_IDS | Cognito issuer and comma-separated permitted public app client IDs |
| USER_MANAGEMENT_BASE_URL / TOKEN_URL / CLIENT_ID / CLIENT_SECRET / SCOPE | Machine OAuth registration for existing live authorization checks |
| CLIENT_MANAGEMENT_BASE_URL / TOKEN_URL / CLIENT_ID / CLIENT_SECRET / SCOPE | Separate machine registration for proposed document-analysis access checks |

The USER_MANAGEMENT_* and CLIENT_MANAGEMENT_* settings each use the prefix shown for every suffix (for example USER_MANAGEMENT_TOKEN_URL). AWS clients use the default credentials provider chain; deployed tasks use IAM roles, not hardcoded keys. HTTPS is required for production authorization endpoints.

S3 uploads currently request SSE-S3. A KMS-only bucket policy needs a KMS storage configuration change before rollout. Bucket access restrictions, storage lifecycle, database privileges, transport encryption/networking, endpoint roles, shared audit delivery and retention/deletion must be resolved before production exposure. The application does not provision these resources.

## Implementation status

Service code, contracts, model preparation, two container definitions and integration documentation are implemented. Actual model weights are not supplied. Model parity, latency/memory, Docker builds, PostgreSQL runtime and live AWS permissions have not been verified here. The Client Management access-check endpoint is not implemented in its owning service yet. Frontend, shared CI/image publishing and Terraform are deferred by scope.
