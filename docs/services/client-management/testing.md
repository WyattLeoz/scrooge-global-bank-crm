# Client Management testing

Use Java 25 and Docker. From `services/client-management/`, run:

```sh
mvn test
mvn verify
```

`test` covers unit/slice checks; `verify` includes PostgreSQL integration coverage. Exercise permission allow/deny cases, ownership/entity isolation, manual-review changes, transaction-import idempotency and durable audit intent. Report mocked authorization/shared-audit boundaries explicitly rather than claiming live acceptance.

Bank file import has its own checks. Unit tests cover the record rules (`SourceRecordValidatorTest`), CSV v1 parsing and content sniffing against every demo fixture (`BankFileParserTest`, `BankFileFormatSnifferTest`), both stores (`S3BankFileStoreTest` against an in-memory S3 client that records each request, so it also proves the listed prefixes and the plain copy; `LocalDirectoryBankFileStoreTest`) and the importer's decisions (`BankFileImportServiceTest`). PostgreSQL ITs import every fixture against `manifest.json` (`BankFileImportIT`), prove a chunk commits whole (`BankFileChunkAtomicityIT`) and that V31/V32 keep the previous release working (`BankFileMigrationCompatibilityIT`). The S3 tests use a fake, so they do not prove the bucket policy, KMS or S3's own checksum behaviour; check those on dev.

NRIC/FIN has its own checks:

- `NricTest` covers normalising, format, every prefix's check letter (including the M table at remainder 8) and the masked `toString`.
- `NricProtectorTest` runs the shared vectors in `src/test/resources/nric-vectors.json`, and checks that a ciphertext moved to another client or entity fails to decrypt. The frontend (`tests/nric.test.mjs`) and the document reader (`tests/test_nric.py`) run the same vectors.
- `ClientServiceTest` covers required-on-create, uniqueness, keep-or-replace on edit and masked audit values. `OnboardingChecksTest` and `ClientOnboardingServiceTest` cover the NRIC/FIN Match outcomes and that only a hash reaches the document.
- `ClientNricIT` runs against PostgreSQL. It checks:
  - the stored row and AAD-bound decryption;
  - masks in the API and audit;
  - log capture with no full number;
  - `409` for a duplicate, including against a soft-deleted client;
  - the unique index under a race;
  - document match, mismatch and can't-tell.
- `ClientNricMigrationCompatibilityIT` proves that V33 and V34 keep the previous release's inserts and updates working.

After an API change, regenerate the frozen contract and its hash, then the frontend types:

```sh
mvn verify -Dit.test=OpenApiIT -Dtest=NoSuchTest -Dsurefire.failIfNoSpecifiedTests=false -Dcrm.regenerate-openapi=true
shasum -a 256 openapi/client-management-v1.json | cut -d' ' -f1 > src/test/resources/contracts/compatibility/client-management-v1.sha256
(cd ../../frontend && npm run generate:types)
```

- [Manual-review scenarios](manual-verification.md)
- [Transaction-import scenarios](transaction-scenarios.md)
- [Load and transition probes](load-testing.md)

## Authorization burst through User Management

An opt-in local measurement of the path the JMeter burst takes: 105 simultaneous first sign-ins sent to a just-started Client Management, which checks each with a separately running User Management over real HTTP, with its real 250 ms timeout, breaker, machine-token fetch and JWK set fetch. A local fake Cognito signs the tokens. Start User Management's `AuthorizationServeIT`, then this, with the same directory:

```bash
(cd ../user-management && mvn verify -Dtest=NONE -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=AuthorizationServeIT -Dserve=true -Dserve.dir=/tmp/burst) &
mvn verify -Dtest=NONE -Dsurefire.failIfNoSpecifiedTests=false -Dit.test=AuthorizationBurstThroughClientManagementIT -Dburst=true -Dburst.dir=/tmp/burst
```

It prints each burst's latency, statuses (404 means the check passed; 503 means it failed or the breaker was open), machine-token and JWK set requests, and the breaker state. `-Dburst.warm-up=false` turns off the [startup warm-up](setup.md#startup-warm-up); `-Dburst.prime=N` and `-Dburst.prime-refused=N` send N real or token-refused requests first; `-Dburst.token-delay-ms` slows the fake token endpoint. Measured on 7 November 2026: without the warm-up all 105 took over 250 ms, 11 were refused with 503 and Client Management fetched 105 machine tokens; with it none was refused, no token was fetched during the burst, and callers saw about 250 ms. Both services run on this machine's CPUs against local PostgreSQL, so the numbers show where time goes, not deployed latency.

## Onboarding upload regression

From the repository root:

```sh
mvn -f services/client-management/pom.xml -Dtest=ClientOnboardingServiceTest,GlobalExceptionHandlerTest,PublicOnboardingMultipartTest test
```

The domain tests cover exact decimal PDF/image limits and rejection before storage, queueing or token consumption. `PublicOnboardingMultipartTest` sends anonymous HTTP multipart requests through an embedded servlet server with production multipart properties and a mocked onboarding service. It verifies two maximum-sized PDFs reach the service and oversized parts or total requests return 413. This proves parser behavior, not S3, Bedrock or deployed WAF acceptance.
