# Disaster recovery

How dev survives each kind of failure, how long recovery takes, and how to restore data. The targets are the brief's: **RTO 12 hours, RPO 12 hours**. Terraform is in `terraform/environments/dev` (`backup.tf`, `modules/aurora`); the GitHub workflows are in [cloud operations](operations.md).

**This account can use only ap-southeast-1.** The course AWS Organization's service control policy denies every other region (AWS Backup in ap-southeast-2 was refused on the first apply). So there is no copy of the data outside Singapore, and losing the region cannot be recovered within this account. Every target below except the region row is met inside ap-southeast-1.

## Targets by failure

| Failure | What happens | Recovery | RTO | RPO |
| --- | --- | --- | --- | --- |
| One service task stops | The load balancer stops sending it requests; ECS starts a replacement. Each service keeps at least 2 tasks across both AZs. | Automatic | Minutes | None |
| A bad release | The deployment circuit breaker rolls the service back to the last working task definition. | Automatic; migrations are not undone (see [failed deployments](operations.md#failed-deployments)) | Minutes | None |
| One AZ fails | Tasks, the internal load balancer and NAT run in both AZs. ECS replaces lost tasks in the other AZ. | Automatic | Minutes | None |
| Aurora writer fails | Aurora promotes the reader in the other AZ (promotion tier 1) and moves the cluster endpoint to it. | Automatic | About 30 s to a few minutes | None (shared storage) |
| Valkey primary fails | ElastiCache promotes the replica (Multi-AZ, automatic failover). Transaction pages read Aurora meanwhile. | Automatic | About a minute | Cache only; rebuilt from Aurora |
| Vexa's notetaker host fails, or its AZ | The ASG's EC2 health check replaces the host in either AZ, starting the stopped spare from its warm pool, which already has Vexa's 2.3 GB image; ECS then starts Vexa. With no spare ready, it launches a new host, which pulls the image first. A bot in a call is lost; the Agent is told to upload the call's transcript, and what the bot heard is still offered. | Automatic | Estimated a few minutes with the spare, 10–15 min without; neither measured | What the bot heard after the host died |
| Data deleted or corrupted by mistake | Aurora point-in-time restore (any second in the last 7 days), audit table PITR (35 days), documents bucket versions and AWS Backup recovery points. | Manual, [below](#restore-data-in-this-region) | Hours | Seconds (Aurora, audit table); 12 h for a whole-bucket restore |
| Singapore region lost | Nothing in ap-southeast-1 answers, and no backup exists elsewhere: the account's policy allows no other region. | None in this account. Production would run in an account whose policy allows a second region, set `enable_cross_region_backup`, and rebuild as [below](#rebuild-in-another-region). | Not met in this account (12 h with the copy, not rehearsed) | Not met in this account (12 h with the copy) |

The AWS Backup schedule is every 12 hours (`cron(0 0/12 * * ? *)`), and each recovery point is kept 7 days. Inside the region, Aurora's own backups (`aurora_backup_retention_days`, 7) and DynamoDB PITR give much finer recovery.

## Backups

| Data | In-region | Copy in ap-southeast-2 (only with `enable_cross_region_backup`, off here) |
| --- | --- | --- |
| Aurora cluster (all service databases) | Automated backups for 7 days, PITR to the second; AWS Backup every 12 h | AWS Backup copy, 7 days |
| Audit table (DynamoDB) | PITR, 35 days; AWS Backup every 12 h | AWS Backup copy, 7 days |
| Documents bucket | Versioning; AWS Backup every 12 h | AWS Backup copy, 7 days |
| Valkey | None: a cache, rebuilt from Aurora | – |
| Lake (S3 Tables) | None: rebuilt by the next export | – |

Vault: `scrooge-crm-dev-backup` (ap-southeast-1, main key). With `enable_cross_region_backup` on, also `scrooge-crm-dev-backup-copy` (ap-southeast-2, its own key). To see the last jobs:

```sh
aws backup list-backup-jobs --by-backup-vault-name scrooge-crm-dev-backup --region ap-southeast-1 --max-results 10
aws backup list-copy-jobs --region ap-southeast-1 --max-results 10
```

Dev stays destroyable: `aurora_deletion_protection` and `aurora_final_snapshot` are off, and `backup_force_destroy` lets destroy delete both vaults with their recovery points. A production deployment sets the first two to `true` and the third to `false`. `enable_cross_region_backup` is `false` by default because of the account's region policy; `true` adds the copy, its vault and its key in `backup_region`, for an account that allows that region. Turning it off after the ap-southeast-2 key was made schedules that key's deletion (7 days).

## Restore data in this region

Every restore is an approved change: say what is restored, to which time, and why. Never restore over live data without a check of the restored copy first.

**Aurora, point in time.** Restore into a new cluster, check it, then replace dev's cluster from a snapshot of it.

```sh
aws rds restore-db-cluster-to-point-in-time --region ap-southeast-1 \
  --source-db-cluster-identifier scrooge-crm-dev-aurora \
  --db-cluster-identifier scrooge-crm-dev-aurora-pitr \
  --restore-to-time 2026-11-03T01:00:00Z \
  --db-subnet-group-name scrooge-crm-dev \
  --vpc-security-group-ids <the scrooge-crm-dev-database security group ID> \
  --serverless-v2-scaling-configuration MinCapacity=0.5,MaxCapacity=4
aws rds create-db-instance --region ap-southeast-1 --db-cluster-identifier scrooge-crm-dev-aurora-pitr \
  --db-instance-identifier scrooge-crm-dev-aurora-pitr-1 --db-instance-class db.serverless --engine aurora-postgresql
```

Check the data from a database-tools task. Then snapshot the restored cluster (`aws rds create-db-cluster-snapshot`), and run **dev > apply** with `aurora_restore_snapshot` set to the snapshot ARN and the cluster marked for replacement (`-replace=module.aurora.aws_rds_cluster.main`, a reviewed Terraform change). Terraform recreates `scrooge-crm-dev-aurora` from the snapshot; the services reconnect to the same endpoint. Delete the `-pitr` cluster afterwards. Database logins and their secrets come back with the data, so no provisioning is needed.

**Audit table.** Restore into a new table and read it for the investigation:

```sh
aws dynamodb restore-table-to-point-in-time --region ap-southeast-1 \
  --source-table-name scrooge-crm-dev-audit --target-table-name scrooge-crm-dev-audit-restored \
  --restore-date-time 2026-11-03T01:00:00Z --sse-specification-override Enabled=true,SSEType=KMS
```

The live table is append-only (see [centralized audit](../services/user-management/audit.md)), so it is not replaced; copying missing records back is a reviewed one-off. A restored table has no resource policy; it is a working copy, so delete it after the investigation.

**Documents.** For one file, restore an earlier version from the bucket's versions. For many, start an AWS Backup restore job from a `scrooge-crm-dev-backup` recovery point into the same bucket.

## Rebuild in another region

**Not possible in this account:** its service control policy denies ap-southeast-2 and every region but ap-southeast-1, and with `enable_cross_region_backup` off there are no copies to restore. These steps are what a production deployment would follow, in an account whose policy allows a second region and with `enable_cross_region_backup` on beforehand.

Used only if ap-southeast-1 is unavailable for longer than the RTO allows. The root accepts `aws_region = "ap-southeast-2"` with AZs `ap-southeast-2a` and `ap-southeast-2b`, and then sends its own backup copies back to ap-southeast-1 (`backup_region`).

Besides the copies, a rebuild needs these first (each an approved change):

- **State.** The state bucket is in ap-southeast-1. Create one in ap-southeast-2 and initialise with `terraform init -reconfigure -backend-config=bucket=<new bucket> -backend-config=region=ap-southeast-2`.
- **Images.** ECR repositories are in ap-southeast-1 (foundation) with no cross-region replication. Rebuild and push the images to repositories in ap-southeast-2, or add replication to foundation beforehand.
- **Database certificates.** The images carry only the ap-southeast-1 RDS certificate bundle (`locals.tf` `database_ca_bundle`); add ap-southeast-2's before connecting.
- **Operator secrets and SES.** The operator secrets and the SES sender identity are in ap-southeast-1; recreate them in ap-southeast-2.

Then:

1. In ap-southeast-2, find the latest copies in `scrooge-crm-dev-backup-copy` (`aws backup list-recovery-points-by-backup-vault`).
2. Restore the audit table recovery point as `scrooge-crm-dev-audit` and import it (`terraform import aws_dynamodb_table.audit scrooge-crm-dev-audit`).
3. Run Terraform with `aws_region = "ap-southeast-2"`, the ap-southeast-2 AZs, `backup_region = "ap-southeast-1"` and `aurora_restore_snapshot` set to the copied Aurora snapshot's ARN. Start it like a new environment ([first application startup](setup.md#first-application-startup)); migrations find the restored schema up to date.
4. Restore the documents recovery point into the new documents bucket.
5. Cognito users are not backed up: staff are invited again, and their CRM records, which are in Aurora, are kept.
6. The website address changes (a new CloudFront distribution). Tell the users.

## Drill

A point-in-time restore drill on dev, following [Aurora, point in time](#restore-data-in-this-region) up to the check and then deleting the `-pitr` cluster, takes about an hour and costs about USD 1. It runs only with the owner's approval. Record the date, the restore time chosen and how long each step took here.

| Date | Drill | Result |
| --- | --- | --- |
| – | Not yet run | – |
