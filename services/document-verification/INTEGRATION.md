# Integration contract

## Workflow

1. Authenticated caller submits one original JPEG/PNG image for a client with an `Idempotency-Key`.
2. API checks live User Management authorization and client-level access, stores private bytes, and returns HTTP 202 with an analysis ID and status URL.
3. A durable PostgreSQL worker claims the job with a lease. OCR and tampering inference run independently.
4. Caller polls status. `COMPLETED` means both components produced results; `PARTIAL` means one failed; `FAILED` means neither succeeded. Failures never imply an untampered document.
5. Human reviewer uses extracted text, field candidates and the tampering mask. Existing Client Management manual verification remains a separate operation.

## Tester deployment

The explicit `tester` profile authenticates one tester and permits one configured test client UUID. It uses real AWS processing without either management service or Cognito. See [TESTER.md](TESTER.md) and [tester.env.example](tester.env.example) for its repeatable settings and commands. The external integrations below remain required for the normal production profile.

## Required external integration

The current Client Management `/verify` approves a profile manually. It is not this analysis route.

Client Management must implement a separate machine-authenticated access decision before production use:

`POST /internal/v1/document-analysis-access-checks`

Request: `{"actorId":"UUID","clientId":"UUID","action":"SUBMIT_DOCUMENT_ANALYSIS|READ_DOCUMENT_ANALYSIS"}`.
Response: `{"allowed":true}`. Non-2xx, empty or malformed response fails closed. The service must check live actor permissions and client ownership; it must not trust a claimed role from the caller. This interface is proposed, not present in Client Management yet.

The API calls existing User Management `POST /internal/v1/authorization-checks` first using the JWT subject, origin_jti and auth_time. Every submission and poll performs current authorization; polling does not mark user activity. Human access tokens are not forwarded to other services. Machine OAuth client credentials require distinct registered scopes/configuration for each receiving service. Deploy only after both dependencies and their machine permissions exist.

## Storage and reliability

Private S3 keys contain generated identifiers, never names or filenames. Database contains object references, SHA-256 hashes, dimensions and result JSON. Original bytes are never resized or recompressed. Mask artifacts use white=flagged, black=unflagged and original image dimensions.

Duplicate idempotency keys are scoped to actor and client. Different bytes with the same key return 409. Jobs survive process restart and expired worker leases can be reclaimed. Persisting an upload and database insertion cannot form one transaction; orphan uploads need an S3 lifecycle policy. Retention, deletion, encryption keys and access logging are Terraform/deployment decisions, not silently provisioned here.

OCR uses DetectDocumentText, not a country-specific identity parser. Generic field candidates are optional heuristics; absence/ambiguity must be visible. No cross-check with a client profile is implemented yet.

## Model semantics

Model artifact must identify source revision, source-file hashes, converted checkpoint hash, version and rights review. Runtime strictly loads all weights, including backbone weights, from a tensor-only state dictionary. No random-weight fallback, global unpickler patch, automatic model download or training occurs.

Pixel values from CueNet are scores for tampering, not calibrated probabilities. API reports max pixel score, flagged fraction, threshold and binary PNG mask. Any heuristic reviewer flag is separate from proof of authenticity. Full-image inference can need significant memory; supported dimensions must be benchmarked before increasing limits.

## Rollout

Provision with Terraform later: private S3, service database/schema, task role, API container hosting, SageMaker execution role/model/endpoint and permissions, private networking, secrets, monitoring and retention. Start with one endpoint instance only after price/capacity approval. The Java adapter uses a configured endpoint name, so the application does not need to change when the container moves from local development to SageMaker.

No Terraform apply, endpoint creation or paid inference is performed by service build commands. Do not expose the development profile outside a local computer. See model-inference/README.md for artifact preparation and container serving.
