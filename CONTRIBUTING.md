# Contributing

This repository uses **trunk-based development**. `main` is the only long-lived branch and is always releasable.

## Working on a change

1. Branch from an up-to-date `main`: `git switch -c <type>/<short-topic>`, for example `feat/client-export` or `fix/account-replay`.
2. Keep the branch small and short-lived. Merge within about a day; split larger work into slices that are safe to ship.
3. Hide unfinished behaviour behind a feature flag instead of holding the branch open. Flags are plain Spring properties under the module's own namespace, `crm.<module>.features.<name>`, default `false`, and are removed once the feature is fully on.
4. Open a pull request against `main`. It merges when the **`ci-gate`** check is green, then squash or rebase. `main` keeps a linear history.
5. Delete the branch after merging.

Commit messages follow [Conventional Commits](https://www.conventionalcommits.org/), scoped by service: `feat(client-management): …`, `fix(account): …`, `ops(audit): …`.

## Continuous integration

`.github/workflows/ci.yml` runs on every pull request and on every push to `main`.

- **Per-service jobs** (User Management, Client Management, Account Management) run the full Java 25 suite, including the Docker-backed integration tests, and build the image. They run only when that service changes. A change to shared contracts (`services/user-management/src/test/resources/contracts/`), `infra/`, the root `pom.xml` or the workflow runs all three.
- **Repository-wide checks** always run: CloudFormation lint, Terraform `fmt`/`validate`, workflow lint, a secret scan, and shared audit contract compatibility.
- **`ci-gate`** is the single required check. Skipped jobs count as passing; failed or cancelled jobs do not.

## Building locally

Java 25 and Docker are required.

```sh
mvn verify                                # every service, from the repository root
cd services/client-management && mvn verify   # one service
cd services/account-mgmt && ./mvnw verify     # Account uses its Maven wrapper
python3 scripts/check-shared-audit-contracts.py
```

## Repository settings (maintainers)

Protect `main`:
- require a pull request and the `ci-gate` status check;
- require linear history;
- block force pushes.

The former long-lived branches `microservice/account-mgmt`, `microservice/client-mgmt` and `microservice/user-mgmt` are fully merged and can be deleted with `git push origin --delete <branch>`. Rebase any other remaining feature branch onto `main` and merge it through a pull request.
