# Client Management testing

Use Java 25 and Docker. From `services/client-management/`, run:

```sh
mvn test
mvn verify
```

`test` covers unit/slice checks; `verify` includes PostgreSQL integration coverage. Exercise permission allow/deny cases, ownership/entity isolation, manual-review changes, transaction-import idempotency and durable audit intent. Report mocked authorization/shared-audit boundaries explicitly rather than claiming live acceptance.

- [Manual-review scenarios](manual-verification.md)
- [Transaction-import scenarios](transaction-scenarios.md)
- [Load and transition probes](load-testing.md)
