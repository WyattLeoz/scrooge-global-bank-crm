# Client Management testing

Use Java 25 and Docker. From `services/client-management/`, run:

```sh
mvn test
mvn verify
```

`test` covers unit/slice checks; `verify` includes PostgreSQL integration coverage. Exercise permission allow/deny cases, ownership/entity isolation, manual-review changes, transaction-import idempotency and durable audit intent. Report mocked authorization/shared-audit boundaries explicitly rather than claiming live acceptance.

Bank file import has its own checks. Unit tests cover the record rules (`SourceRecordValidatorTest`), CSV v1 parsing and content sniffing against every demo fixture (`BankFileParserTest`, `BankFileFormatSnifferTest`), both stores (`S3BankFileStoreTest` against an in-memory S3 client that records each request, so it also proves the listed prefixes and the plain copy; `LocalDirectoryBankFileStoreTest`) and the importer's decisions (`BankFileImportServiceTest`). PostgreSQL ITs import every fixture against `manifest.json` (`BankFileImportIT`), prove a chunk commits whole (`BankFileChunkAtomicityIT`) and that V31/V32 keep the previous release working (`BankFileMigrationCompatibilityIT`). The S3 tests use a fake, so they do not prove the bucket policy, KMS or S3's own checksum behaviour; check those on dev.

After an API change, regenerate the frozen contract and its hash, then the frontend types:

```sh
mvn verify -Dit.test=OpenApiIT -Dtest=NoSuchTest -Dsurefire.failIfNoSpecifiedTests=false -Dcrm.regenerate-openapi=true
shasum -a 256 openapi/client-management-v1.json | cut -d' ' -f1 > src/test/resources/contracts/compatibility/client-management-v1.sha256
(cd ../../frontend && npm run generate:types)
```

- [Manual-review scenarios](manual-verification.md)
- [Transaction-import scenarios](transaction-scenarios.md)
- [Load and transition probes](load-testing.md)
