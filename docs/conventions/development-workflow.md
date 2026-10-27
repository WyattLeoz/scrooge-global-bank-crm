# Development workflow

Use trunk-based development: branch from `main`, keep changes focused, open a pull request and merge only after the required `ci-gate` succeeds. Do not use permanent per-service integration branches. Each component builds, tests, versions and deploys independently using its own build configuration.

## Validation policy

Run checks appropriate to the affected behaviour. Use the component's testing page for commands rather than treating one language's build as a repository-wide check. Java integration suites need Docker; frontend mock-backed journeys do not prove live sign-in. Terraform changes require the affected validation/tests/plans, with apply as a separately approved action.

For documentation-only changes, check links/anchors, reachability, ownership, stale paths and `git diff --check`. Application suites are not necessary without behaviour changes. A docs change inside a component can still select that component's CI job.

Report commands actually run, skipped coverage and unavailable dependencies. Do not describe local/fake-boundary tests as live-provider or deployed acceptance. The repository does not configure local Git hooks to enforce CI checks.

## CI and delivery

[CI](../../.github/workflows/ci.yml) selects affected services and frontend checks, requires executed Java integration tests, builds/scans images, runs applicable AI safety evals, deployment-tool tests, secret scanning, migration checks and Terraform validation/plans. `ci-gate` aggregates required jobs.

[Build & Deploy](../../.github/workflows/cd.yml) resolves independent artifact versions on its configured branches, reuses published versions, and builds/scans only missing image versions. Deployment must use reviewed revision-specific artifacts and the intended environment inputs. Its [deployment procedure](../cloud/operations.md#deploy-updates) owns operation/stage details; conventions define the contribution and verification rules.
