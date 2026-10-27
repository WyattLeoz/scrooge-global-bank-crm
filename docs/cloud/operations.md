# Cloud operations

Use GitHub Actions **Infrastructure Operations** for manual lifecycle operations. Select the intended branch and commit before running it. Dev mutations support `main` and `test/terraform-test`; foundation/security mutations require `main`.

## Environment controls

| Task | Target | Operation | Effect |
| --- | --- | --- | --- |
| Preview configuration | `dev` | `plan` | Shows changes without applying them. |
| Start, change inputs or recover startup | `dev` | `apply` | Runs full provisioning, migrations and rollout for the selected revision. |
| Pause | `dev` | `pause` | Stops API tasks and removes paused infrastructure such as NAT/cache while retaining accounts and database data. |
| Resume | `dev` | `resume` | Deploys the latest successfully published release for the selected branch, preserving saved integration choices and data. |
| Preview teardown | `dev` | `destroy-plan` | Shows the resources and data affected. |
| Destroy | `dev` | `destroy` | Requires confirmation `destroy-dev`; removes disposable dev resources/data. |

Run Plan before an approved Apply; run Destroy Plan before an approved Destroy. Pause requires a running environment; resume requires a paused environment. Resume selects the latest complete published artifact mapping for the selected branch, checks image/frontend availability, runs migrations before enabling application services, and publishes the selected frontend. It preserves saved integration choices. The workflow logs **Ready:** and the application URL after successful startup/resume.

## Deploy updates

Merging to `main` triggers **Build & Deploy**. The workflow also accepts `test/terraform-test`; run CI successfully for that revision before using the test branch. CD publishes immutable application/migration images, database tools and frontend assets. It deploys automatically only while dev status is `running`; absent or paused environments receive artifacts without a deployment.

Each artifact uses the full Git SHA of the latest commit affecting its build inputs, resolved from the selected checkout's complete history. CD checks ECR and builds, scans and publishes only missing versions. Application images, each service's Flyway image, database-tools, the simulator and frontend are versioned independently. Unchanged published images are reused without another CD scan. Required images fail on HIGH/CRITICAL findings; the lake keeps its existing fixed-vulnerabilities-only scan policy and optional failure handling. Migration, database-tools and simulator builds now pass through the same scan step before publication.

The artifact selection summary lists built/reused images and optional repositories that do not exist yet. Application selection follows each Dockerfile's copied source/dependency files and Docker ignore rules; service README changes do not rebuild an application. Shared build-runner or CD workflow changes invalidate all image versions. Migration SQL/shared Flyway recipe changes select the relevant migration images; simulator and database-tools changes select their own images. Keep the build-input declarations in `scripts/deploy/artifacts.py` aligned with Dockerfile COPY/ADD instructions when adding dependencies.

Git history supplies a complete artifact mapping for any selected revision, rather than comparing only the last push. A later documentation-only push still retries an unpublished version from an earlier failed run. Missing images are rebuilt; an unexpected AWS authorization/API error fails selection rather than being treated as a cache miss. On the first run of this refactor, expect all artifacts to build because the shared build recipe has changed. Full history (`fetch-depth: 0`) is required for selection, CD deployment and manual Apply.

The release record stores application tags in `images`, migration tags in `migrations`, and separate `tools`, `simulator` and `frontend` revisions. Manual Apply resolves the mapping for its checkout revision; Resume selects the latest published mapping for its branch. Older release records fall back to their application tags for migrations and tools tag for the simulator. Normal deployments update an application only when its task definition changes, including runtime configuration changes, and preserve autoscaled desired counts. Existing demo-seed/simulator refresh and migration/setup checks still run.

CD records a non-secret `releases/<branch>/latest.json` manifest in the existing frontend artifact bucket after required artifacts (including currently enabled optional workloads) are available. It records a publication even while dev is paused or absent; the paused environment itself is left stopped. The manifest contains the source revision and independent image/migration/tools/simulator/frontend tags. It does not rebuild or retag reused images. Failed required builds/scans never reach publication, so Resume continues selecting the last successfully published release. Older CD reruns cannot replace a newer publication, and identical reruns do not rewrite the manifest.

Resume uses the manifest for its selected branch (`main` and `test/terraform-test` are separate), merges only artifact versions into the saved environment settings, and saves the previous release for recovery. If no manifest exists yet, it reports that it is resuming the saved release; the next successful CD run establishes the new handoff. Missing/expired selected artifacts or unreadable/invalid manifests stop Resume before infrastructure/status mutations rather than silently mixing releases. Existing frontend build retention still applies; rebuild expired artifacts through CD before retrying. Resume neither changes Terraform resources outside the selected dev root nor publishes new container images.

Migrations run before application revisions switch. Ordinary deployments preserve autoscaled desired counts; manual Apply and Resume restore configured minimum counts. The frontend publisher copies the chosen build to the runtime bucket, writes environment-specific `runtime-config.json` and invalidates the relevant CloudFront paths.

Changing optional integrations requires **Infrastructure Operations > dev > apply** with the intended inputs. Subsequent automatic deployments and resume reuse recorded choices. Do not infer feature acceptance from available infrastructure switches.

## Database tasks

Cloud migrations are workflow-managed one-off ECS tasks, not commands to run against Aurora from a workstation. Service SQL stays with its application and is packaged into a separately versioned Flyway migration image. Runtime roles remain restricted; migrations use separate service-owned logins. Follow the [schema compatibility rules](../conventions/database-migrations.md).

Full Apply provisions databases/roles before migrations. Regular CD does not run the provisioning task. Migration failure stops application rollout; inspect the failed ECS task's CloudWatch stream before retrying. Importer provisioning preserves an existing independent importer password across repeated startup; external bank OAuth settings are operator-supplied, not generated by Terraform.

The dev seed task gives Agents synthetic clients, accounts, transactions and cases and skips existing seeded data. Seed or lake-setup failures produce warnings and may leave those optional features unavailable while the main environment starts; later deploy/resume retries them. A new or changed simulator roster is followed by a simulator restart.

## Failed deployments

1. Open the failed Actions run and identify whether artifact publishing, Terraform, provisioning, migration or ECS rollout failed. For a failed one-off task, follow its CloudWatch log stream; for rollout, inspect the ECS service deployment/events.
2. Fix the failed prerequisite or configuration, and ensure artifact jobs succeeded for the intended revision.
3. For incomplete startup/deployment status, run **Infrastructure Operations > dev > apply** on that revision with the intended integration inputs. Wait for **Ready:**. Do not manually set the status parameter to `running`.

Operational markers are `/scrooge-crm-dev/status`, `/scrooge-crm-dev/release` and `/scrooge-crm-dev/previous-release`. The previous release is saved after infrastructure Apply and before migrations; if that earlier stage failed, inspect release-parameter version history. Confirm retained images/frontend artifacts exist before planning recovery to an older revision.

There is no automatic full-release rollback command. Container rollback does not undo schema/data changes; use a compatible revision or a reviewed roll-forward fix. Restoring state, reversing Terraform addresses or restoring database data requires a separately reviewed procedure. Do not edit Flyway history or remove moved blocks to hide a failure.

For missing audit delivery, follow [User Management's audit troubleshooting](../services/user-management/audit.md). For empty lake results, inspect the setup/export task and completion of the first scheduled export. Failed sign-in needs the deployed runtime configuration, invitation/onboarding and MFA checked, rather than a repeated infrastructure apply.

## Teardown and retention

Dev destruction is not a pause: its data buckets, Aurora data, runtime identities and runtime secrets can be removed. Aurora is configured without a final snapshot and disposable buckets may be emptied during destroy. Review the actual destroy plan and arrange any required export/backup before proceeding.

Bootstrap state, foundation artifacts/operator configuration and persistent security are separate roots and survive dev destruction. Foundation/security teardown is an end-of-project action: use the matching target's **destroy-plan**, review retained data/protections and only then **destroy** with `destroy-foundation` or `destroy-security` on `main`.

Normal persistent Apply rejects resource deletion/replacement. CloudTrail/bucket `prevent_destroy` protections require an explicit reviewed configuration change before final teardown. The runner does not unlock resources or automatically purge retained artifact/log versions; nonempty protected resources may block destruction. Handle bootstrap last through its separately approved administration process, keeping recovery copies secure.

## Validation helpers

From the repository root, `python scripts/check-shared-audit-contracts.py` checks shared audit contracts. `scripts/require-executed-its.py` checks Java integration-test reports; use the report-path arguments shown in CI. `scripts/grant-shared-audit-scopes.sh` changes AWS configuration and requires its own infrastructure review, rather than serving as a deployment retry.
