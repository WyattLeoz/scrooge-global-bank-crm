# Cloud setup

Use this guide for initial setup of the repository's shared AWS environment in `ap-southeast-1`. For later deployments, pause/resume and teardown, use [cloud operations](operations.md).

## Prerequisites

- Access to the project AWS account and this GitHub repository's Actions workflows.
- The repository variable `AWS_TERRAFORM_ROLE`, with OIDC trust for the selected repository/branch and permissions for the target roots. Workflows use this role; they do not use local credentials.
- For local Terraform administration: Terraform 1.14 or later, the AWS CLI and an authenticated project profile. CI uses Terraform 1.14.0 and committed provider lockfiles.
- Repository variables `LEGAL_ENTITY_ID` (defaults to `sg`; the Terraform input `legal_entity_id`, 1 to 64 letters, digits or hyphens, set once because existing data is stored under it).

## Terraform layout

| Root | Purpose | Lifetime |
| --- | --- | --- |
| `terraform/bootstrap/` | S3 Terraform state backend | Independently administered |
| `terraform/foundation/` | Image repositories, frontend artifacts, operator configuration, the SES sender and the site domain | Persistent |
| `terraform/security/` | GuardDuty, CloudTrail and protected audit storage | Persistent |
| `terraform/environments/dev/` | Application infrastructure and runtime data | Disposable |
| `terraform/modules/` | Networking, ECS, ALB, Aurora, Valkey, Cognito, queues and frontend/API edge | Part of the calling root's state |

Reusable modules have no independent deployment step. Their source, `variables.tf` and `outputs.tf` define their interfaces. A module in configuration does not establish that its application integration is enabled.

## State backend

The committed backends use the existing `scrooge-crm-g1-t6-terraform-state` bucket, with separate keys such as `bootstrap/terraform.tfstate` and `foundation/terraform.tfstate`. Normal environment setup does not recreate bootstrap.

For an explicitly requested state-foundation change, authenticate locally and run from the repository root:

```bash
terraform -chdir=terraform/bootstrap init
terraform -chdir=terraform/bootstrap validate
terraform -chdir=terraform/bootstrap plan -out=bootstrap.tfplan
```

Apply the reviewed saved plan only after approval. Backend/state migration is a separate administration task; check existing state before importing anything, and never manage one resource in two states. Keep state and saved plans out of Git.

## Persistent resources

From GitHub Actions, open **Infrastructure Operations** on `main`:

1. Select target **foundation**, operation **plan**. Review, then run **apply** with approval.
2. Select target **security**, operation **plan**. Review, then run **apply** with approval.
3. Populate the operator configuration below in Secrets Manager under `scrooge-crm/operator/`. Foundation creates the entries; it does not supply their values.

| Entry | Value format |
| --- | --- |
| `root-email` | Plain-text root account email(s), separated by commas, semicolons or whitespace. |
| `sender-address` | Plain-text sender email configured for the project's SES identity. |
| `staff` | Optional staff seed: one `email, ROLE, First Last` per line; role is `AGENT` or `ADMIN`, and the name is optional. Empty means no staff seeding. |
| `gmail` | Optional JSON object with `google_client_id` and `google_client_secret` from the project's Google OAuth application. |

CloudTrail's bucket `scrooge-crm-<account>-cloudtrail` has S3 Object Lock in governance mode: every log file version is kept 30 days and cannot be deleted or overwritten sooner. Object Lock cannot be turned off once on. The bucket policy denies everyone but the account root user `s3:BypassGovernanceRetention`, `s3:PutObjectRetention` and `s3:PutBucketObjectLockConfiguration`, so the Infrastructure Operations role cannot change the retention either: a later change to `aws_s3_bucket_object_lock_configuration.trail` needs the root user, or the deny statement removed first in a reviewed apply.

### SES sender

Dev injects the existing `scrooge-crm/operator/sender-address` secret into Client Management as `CRM_SES_FROM_ADDRESS` and User Management as `NOTIFICATION_SENDER_ADDRESS`. Client Management falls back to `test.user@example.com` when its sender setting is absent or blank. The chosen sender must be verified in SES Singapore. Secret updates require replacement ECS tasks; a missing secret reference requires a reviewed dev Terraform Plan/Apply to update the task definition.

Foundation manages the `ses_sender_email` identity (default `demo.user@example.com`) in Singapore. It keeps feedback forwarding enabled, the default MAIL FROM behavior, and no configuration set or SNS notification topics. Email-address identities have no domain DKIM configuration; normal foundation tags apply. SES production access and sending quotas remain account-level settings and are not recreated.

For the agreed delete-and-recreate migration:

1. Merge the configuration and review **foundation > plan**. Resolve unrelated deletions/replacements before deleting the live sender; foundation Apply rejects them. The existing manual identity is not automatically adopted, so creation will fail while it exists.
2. When ready for the sending interruption, delete only the old identity in SES, then run the approved **foundation > apply**. No workflow step deletes it for you.
3. Open the verification email SES sends and follow its link. A successful Terraform Apply does not mean email ownership is verified.
4. Keep `scrooge-crm/operator/sender-address` equal to the `ses_sender_email` output. Application IAM permissions remain in dev; destroying dev leaves the sender intact.

Check verification in the SES console. The `ses_sender_verified` Terraform output reflects the last refresh, not a live check. To avoid deletion and re-verification instead, adopt the existing identity and its feedback/MAIL FROM settings into foundation state before Apply; do not create a second identity for the same address.

Foundation contains the ECR repositories required before CD can publish application/database-tool images, the frontend artifact bucket and the [site domain](#site-domain). Its state key is `foundation/terraform.tfstate`. Security has separate state and keeps CloudTrail/GuardDuty outside disposable dev. Normal persistent Apply refuses deletions and replacements.

For a local foundation plan, the equivalent preparation is:

```bash
terraform -chdir=terraform/foundation init
terraform -chdir=terraform/foundation fmt -check
terraform -chdir=terraform/foundation validate
terraform -chdir=terraform/foundation plan -out=foundation.tfplan
```

### Site domain

The CRM can be served at its own domain, `crm.example.com` (foundation variable `site_domain`), beside the CloudFront address, which keeps working. The domain was already registered to the account in Route 53 Domains. It expires on 2027-05-03 and auto-renew is off.

- **Foundation** ([domain.tf](../../terraform/foundation/domain.tf)) owns:
  - the public hosted zone;
  - the registration's nameservers, pointed at that zone. Terraform adopts the registration and never deregisters it;
  - a DNS-validated certificate for the domain and `*.<domain>` in **us-east-1**, the only region whose certificates CloudFront serves. Route 53 Domains is also us-east-1 only.

  These live in foundation because a zone recreated with dev would get new nameservers on every rebuild.
- **Dev** variable `site_domain` switches it on. It is `crm.example.com` here; empty serves the CloudFront address only. CloudFront then answers for the domain with foundation's certificate over SNI and TLS 1.2+, A and AAAA alias records point it at the distribution, and invitations, onboarding links, the Gmail redirect and the deploy summary all use `https://<domain>`. Set it only after the certificate is issued: dev looks the zone and certificate up by name, and its plan fails until they exist.

In another account, which doesn't own `crm.example.com`, set both `site_domain` variables to a domain registered in that account, or set dev's to `""`.

To turn it on:

1. Run **foundation > plan**, review, then **apply**. The apply waits for the certificate. A nameserver change can take up to 48 hours to reach every resolver. If validation times out, apply again later.
2. Check that `dig NS <domain>` shows the zone's nameservers (foundation output `site_name_servers`) and that `aws acm describe-certificate --region us-east-1 --certificate-arn <site_certificate_arn>` reports `ISSUED`.
3. Set `site_domain` in `terraform/environments/dev/variables.tf` and merge. In the dev plan, the Cognito user pool must be updated in place (only its invitation text changes), never replaced.
4. With `enable_gmail`, add `https://<domain>/api/v1/mailbox/callback` to the Google OAuth client's redirect URIs.

## First application startup

1. Merge the intended revision to `main` and wait for the **Build & Deploy** artifact jobs to publish or reuse the independently versioned application/migration images, database tools and frontend assets selected for that revision. Artifacts may publish while dev is absent; deployment is skipped until it exists.
2. Open **Infrastructure Operations** on the intended revision, target **dev**, operation **plan**.
3. Review the plan, then run **apply** with approval and the intended optional integration inputs below. No separate SHA input is required; the workflow uses its checkout commit.
4. Wait for **Ready:** in the log. The workflow summary and Terraform `deployment.website` output provide the CloudFront URL.

Dev Apply provisions databases/roles, makes the runtime keys, runs service migrations, bootstraps staff, starts the services and publishes the frontend with its environment runtime configuration. Keep the same integration choices when retrying startup. The demo seed then puts each Agent's transaction history into the `bank-files` bucket, and the import shows it within 5 minutes; see [bank transaction files](operations.md#bank-transaction-files).

Parts of dev that cost money even with every optional input off:

- **Cognito Plus tier**, which records sign-in events for the audit log ([failed sign-ins](operations.md#failed-sign-ins)): about USD 0.020 per monthly active user, with no free tier. That is under USD 1 a month for dev's staff, and about USD 60 a month at 3,000 staff.
- **Transaction import** every 5 minutes while dev runs: about USD 3 a month in Fargate time.
- **Sign-in events** Lambda, queue and log group: cents a month at dev's volume.

## Optional integrations

| Workflow input | Prerequisite and use |
| --- | --- |
| `enable_gmail` | Populate `scrooge-crm/operator/gmail` before Apply. Register `https://<cloudfront-host>/api/v1/mailbox/callback` as the Google OAuth redirect URI; Agents then connect their own mailbox in the app. |
| `enable_lake` | Apply foundation and publish the lake-exporter image first, then Apply dev with this input checked. |
| `enable_transaction_simulator` | Apply foundation and publish the simulator/database-tool images first. The synthetic bank then drops a transaction file for the demo accounts into the `bank-files` bucket every 15 minutes, and has an upload page (output `bank_upload_url`) where a person sends a ready-made import scenario or their own file. The bucket and the 5-minute import are there with or without it; see [bank transaction files](operations.md#bank-transaction-files). |
| `enable_notetaker` | Checked by default; untick it to leave the notetaker out. It needs foundation applied and the notetaker-transcription image published by CD (rerun **Build & Deploy** on `main` if no merge has since). A CD deploy keeps whatever the last Apply chose, so a dev applied with it off stays off until the next Apply. Costs about USD 140 a month while dev runs, plus Amazon Transcribe per minute of meeting. |

For the lake, sign in as an Admin and open **Ask the lake** after the first export, normally within 15 minutes. Export runs every 15 minutes; the online judge runs at 02:00 Singapore time. Both schedules are disabled while dev is paused. A failed lake-setup task warns rather than blocking the entire deployment; exports will fail until setup succeeds on a later deploy/resume.

The notetaker ([notetaker.tf](../../terraform/environments/dev/notetaker.tf)) adds:

- **Vexa Lite**, the meeting bot, on a `t3.large` of its own in the ECS cluster. Its Chromium needs 2 GB of shared memory, which Fargate cannot give. Only its API port, 8056, is open, and only to the CRM's tasks, at `vexa.crm.local`. The image is `vexaai/vexa-lite` v0.12.29, pinned by digest and pulled from Docker Hub.
- A `vexa` database on Aurora, made by the setup task like the services' databases. Vexa creates its own tables in it at start.
- The [transcription service](../services/notetaker-transcription/README.md) on Fargate, at `notetaker-transcription.crm.local`: 2 tasks spread across both AZs, scaling out to 6 on CPU like the CRM services.
- Three runtime secrets: the transcription token and Vexa's admin token, which the setup task makes, and the case service's Vexa key. A key task beside Vexa mints that key on Vexa's first start, stores it and restarts the case service.

Vexa's host is in an Auto Scaling group across both AZs with an EC2 health check, so a host that fails its status checks is replaced on its own, from a spare kept stopped with Vexa's image already pulled (a warm pool; a stopped instance costs only its 40 GB volume); see [notetaker failures](operations.md#notetaker-failures). Alarms go to the alarm topic when no Vexa host or task has run for 10 to 15 minutes, and when the transcription service answers over 10 5xx, or Transcribe fails over 10 times, in 5 minutes. The `scrooge-crm-dev-notetaker` dashboard shows bots sent, joined, failed to join and dropped out, minutes transcribed, those errors, and the hosts and tasks running.

Recording is off and Vexa has no object storage, so no audio is kept. Vexa's logs are kept for 7 days. While dev is paused, the instance and both services are removed or stopped. The first start pulls a 2.3 GB image onto a new instance, so the notetaker can take about 10 minutes longer than the rest of dev to come up. If it doesn't, the run warns instead of failing.

Lake data, query state and its S3 Tables resources belong to disposable dev. For SQL access, use Athena workgroup `scrooge-crm-dev-lake` and tables such as `"s3tablescatalog/scrooge-crm-dev-lake"."crm"."cases"`. Evaluation commands are in the [lake testing guide](../services/lake-exporter/testing.md). Model choice is configured through `LAKE_AGENT_MODEL` in [lake.tf](../../terraform/environments/dev/lake.tf).

## Evaluation accounts

For an evaluation, a few staff accounts can be activated without an authenticator app: set Terraform variable `totp_exempt_emails` (comma-separated, default in `terraform/environments/dev/variables.tf`) and clear it afterwards. The accounts are created like any other, and nothing else changes:

- **Admin and Agent:** invite them in the app (Team, Invite user), or list them in the `staff` operator secret before a dev Apply or Resume.
- **Root Admin:** add the email to the `root-email` operator secret and run a dev Apply or Resume. Root accounts cannot be invited.
- **Password:** the invitation email may go nowhere, so set a permanent password in Cognito (user, Set password, permanent). It needs 12 or more characters with upper and lower case, a number and a symbol. Keep it out of the repository.
- **First sign-in:** the account becomes active on its first password sign-in. Disable or delete the accounts after the evaluation.
