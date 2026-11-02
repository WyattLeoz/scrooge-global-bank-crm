# Cloud operations

Use GitHub Actions **Infrastructure Operations** for manual controls. Select the intended revision: dev supports `main` and `test/terraform-test`; foundation/security mutations require `main`.

## Environment controls

| Task | Target | Operation | Result |
| --- | --- | --- | --- |
| Preview changes | `dev` | `plan` | Terraform plan only. |
| Start, change settings or recover | `dev` | `apply` | Provision, migrate and deploy the selected revision. |
| Pause | `dev` | `pause` | Stop services and remove idle infrastructure such as NAT/cache; retain accounts and database data. |
| Resume | `dev` | `resume` | Deploy the latest successfully published release for the branch, keeping saved settings and data. |
| Preview teardown | `dev` | `destroy-plan` | Show what destruction would remove. |
| Destroy | `dev` | `destroy` | Remove disposable infrastructure/data; requires `destroy-dev`. |

Review Plan before an approved Apply, and Destroy Plan before an approved Destroy. Pause requires a running environment; Resume requires a paused one. Successful startup/resume logs **Ready:** and the application URL.

Change optional integrations through **dev > apply** with the intended inputs. CD and Resume keep those choices. Available switches do not establish feature acceptance.

## Deploy updates

Merging to `main` triggers **Build & Deploy**. `test/terraform-test` is also supported; first pass CI for that revision.

- **Running:** publish artifacts and deploy automatically.
- **Paused or absent:** publish artifacts without starting dev. Use Resume for paused dev or Apply for first startup.
- **Versioning:** applications, migrations, database-tools, simulator and frontend have independent revisions. Unchanged published artifacts are reused. Shared build-tool/workflow changes can rebuild all images.
- **Scanning:** Trivy runs in CI only. CD builds separate release images without repeating the scan.

CD records `releases/<branch>/latest.json` in the frontend artifact bucket after required artifacts are available. Failed builds leave the previous publication selected; older reruns cannot replace a newer one.

Resume checks the selected images/frontend, runs migrations before starting services, and publishes the frontend. If no manifest exists yet, it reports that it is using the saved release. Missing/expired artifacts or invalid manifests stop Resume; restore the artifacts through CD before retrying.

Ordinary deployments preserve autoscaled capacity. Apply and Resume restore configured minimum counts. Frontend publication refreshes runtime configuration and invalidates CloudFront paths.

## Database tasks

Migrations run as one-off ECS tasks with separate service-owned credentials, before application rollout. Keep SQL with its service and follow the [migration compatibility rules](../conventions/database-migrations.md).

Full Apply provisions databases/roles; ordinary CD does not. Deploy and Resume therefore refuse a saved release from before Engagement & Outreach until a full Apply has provisioned its database. A failed migration blocks rollout: inspect its CloudWatch task log before retrying. Importer passwords are retained across startup.

Demo seeding skips existing data. Seed/lake-setup failures warn and retry on later deploy/resume; those features may remain unavailable meanwhile. The seed publishes the roster of demo accounts to `runtime/core-banking-roster`; the bank file producer reads it on each run, so nothing is restarted.

With the simulator on, the seed task also gives the transaction import task its `crm_client_importer` login, stored in `runtime/transaction-import-db`. Until the first seed after the simulator is switched on, import runs fail to start; read their log group `/ecs/scrooge-crm-dev/transaction-import`.

## Bank transaction files

With `enable_transaction_simulator`, the synthetic bank drops transaction files into the bucket `scrooge-crm-dev-<account>-bank-files` ([bank-files.tf](../../terraform/environments/dev/bank-files.tf)), and Client Management imports each file as its own import run. Both run as scheduled ECS tasks, disabled while dev is paused or still starting:

| Task | Schedule | Log group (stream prefix) |
| --- | --- | --- |
| Bank file producer (`files.py --once` on the simulator image) | a minute after each 15-minute window closes (UTC) | `/ecs/scrooge-crm-dev/core-banking-simulator` (`files/`) |
| Transaction import | every 5 minutes | `/ecs/scrooge-crm-dev/transaction-import` (`import/`) |

| Prefix | Holds | Kept |
| --- | --- | --- |
| `inbound/` | Files waiting to be imported, such as `transactions_2026-11-02T0900.csv` | Until imported |
| `processing/<runId>/` | The file a run has claimed. A file left here after a crash goes back to `inbound/` on the next run. | Until the run ends |
| `processed/<yyyy>/<MM>/<dd>/` | Imported files, and skipped duplicates with their `<name>.result.json` | 30 days |
| `failed/<yyyy>/<MM>/<dd>/` | Files that failed, each with a `<name>.result.json` giving the run ID, status, reason and counts | 30 days |
| `produced/` | The producer's markers of windows it has sent, so it never sends one twice | 2 days |

The bucket is private, encrypted with the dev KMS key and HTTPS-only. The producer may only write to `inbound/` and `produced/`; the importer lists and reads `inbound/` and `processing/` and moves files between the prefixes. Traffic to S3 goes through the VPC's S3 gateway endpoint; reading the roster secret, pulling images and logging go through the NAT gateway.

To import a file by hand, for example one of the scenario files in `services/client-management/demo/transaction-scenarios/`, copy it into `inbound/` and the next run picks it up, within 5 minutes. Name it `transactions_<yyyy-MM-dd'T'HHmm>.csv` with a time the bank has not used, such as a past date; any other name is recorded as an unsupported format, and a name already imported with different content fails as reused:

```bash
bucket="scrooge-crm-dev-$(aws sts get-caller-identity --query Account --output text)-bank-files"
aws s3 cp 02-partially-successful.csv "s3://$bucket/inbound/transactions_2026-01-01T0000.csv"
aws s3 ls "s3://$bucket/" --recursive | grep 2026-01-01T0000
```

Admins see the result on the **Import runs** page. Your role needs `s3:PutObject` on the bucket and use of the dev KMS key.

## Failed deployments

1. Find the failed stage in Actions. Check CloudWatch logs for one-off tasks and ECS deployment events for rollout failures.
2. Fix the cause and confirm artifact jobs succeeded for the intended revision.
3. For incomplete startup/deployment, run **dev > apply** on that revision with the intended integration settings. Wait for **Ready:**; never manually mark dev as running.

SSM markers: `/scrooge-crm-dev/status`, `/scrooge-crm-dev/release` and `/scrooge-crm-dev/previous-release`. Inspect parameter history when recovering an incomplete operation, and confirm older artifacts still exist.

There is no automatic full-release rollback. Container rollback does not undo migrations: use a compatible release or reviewed roll-forward. Do not edit Flyway history or remove Terraform moved blocks to bypass failures.

For missing audit events, use [audit troubleshooting](../services/user-management/audit.md). For empty lake results, check setup/export tasks. For sign-in failures, check runtime configuration, onboarding and MFA.

If a page shows that Client Management could not be read, search `/ecs/scrooge-crm-dev/client-management` for "User Management did not confirm the caller". Client Management gives each User Management check 250 ms and answers `503` when it runs out. User Management keeps all its database connections open on dev, because opening one takes longer than that.

If Agents can't send the notetaker, check the `vexa` and `notetaker-transcription` ECS services and the `/ecs/scrooge-crm-dev/vexa` log group. Its `key/` streams show whether the case service's Vexa key was minted. A Vexa replacement ends any call a bot is in, and changes to `scripts/db` replace Vexa, since its key task uses the database-tools image.

## Teardown and retention

Destroy removes dev data and identities; Aurora has no final snapshot and disposable buckets may be emptied. Review the destroy plan and arrange required backups first.

Bootstrap, foundation and security survive dev destruction. Foundation/security teardown requires the matching **destroy-plan**, review and **destroy** with `destroy-foundation` or `destroy-security` on `main`.

Persistent Apply rejects deletion/replacement. Protected or nonempty resources can block teardown; the runner does not unlock or purge them. Review protection changes separately. Handle bootstrap last, with explicit approval and recovery copies.

## Validation helpers

From the repository root:

- `python scripts/check-shared-audit-contracts.py`: shared audit contracts.
- `scripts/require-executed-its.py`: Java integration-test reports; use CI's report-path arguments.

`scripts/grant-shared-audit-scopes.sh` changes AWS configuration and needs infrastructure review; it is not a deployment retry.
