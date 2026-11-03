# Development workflow

Use trunk-based development: branch from `main`, keep changes focused, open a pull request and merge only after the required `ci-gate` succeeds. Do not use permanent per-service integration branches. Each component builds, tests, versions and deploys independently using its own build configuration.

## Validation policy

Run checks appropriate to the affected behaviour. Use the component's testing page for commands rather than treating one language's build as a repository-wide check. Java integration suites need Docker; frontend mock-backed journeys do not prove live sign-in. Terraform changes require the affected validation/tests/plans, with apply as a separately approved action.

For documentation-only changes, check links/anchors, reachability, ownership, stale paths and `git diff --check`. Application suites are not necessary without behaviour changes. A docs change inside a component can still select that component's CI job.

Report commands actually run, skipped coverage and unavailable dependencies. Do not describe local/fake-boundary tests as live-provider or deployed acceptance. The repository does not configure local Git hooks to enforce CI checks.

## CI and delivery

[CI](../../.github/workflows/ci.yml) selects affected services and frontend checks, requires executed Java integration tests, builds/scans images, runs applicable AI safety evals, deployment-tool tests, secret scanning, migration checks and Terraform validation/plans. `ci-gate` aggregates required jobs.

Security scanning in CI:

| Job | Tool | What it checks | Blocks merge |
| --- | --- | --- | --- |
| `secrets` | Trivy | Credentials in tracked files | Yes |
| `sast` | Semgrep (`p/default` rules) | Injection, unsafe deserialisation, hardcoded credentials and similar in source; generated API types and tests are excluded | Yes. Only ERROR-severity rules run for now |
| `iac-scan` | Checkov | Terraform roots and modules against AWS best practice | Not yet (soft fail). Fix or accept each finding from the first run with a reason in `.checkov.yaml`, then remove `soft_fail` |
| image scan in `service-validation` | Trivy | HIGH and CRITICAL vulnerabilities in built service images | Yes |

[ZAP baseline](../../.github/workflows/zap-baseline.yml) is a separate, manual workflow: a passive OWASP ZAP scan of the running dev website (no attacks, no sign-in). Start dev, then dispatch it with the `website` output (`https://<id>.cloudfront.net`; it refuses any other host). The report is the `zap-baseline-report` artifact and never fails the run. It is not part of `ci-gate`.

[Build & Deploy](../../.github/workflows/cd.yml) resolves independent artifact versions on its configured branches, reuses published versions, and builds/scans only missing image versions. Deployment must use reviewed revision-specific artifacts and the intended environment inputs. Its [deployment procedure](../cloud/operations.md#deploy-updates) owns operation/stage details; conventions define the contribution and verification rules.
