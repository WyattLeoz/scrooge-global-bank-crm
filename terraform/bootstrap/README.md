# Terraform bootstrap

This configuration manages the private, encrypted and versioned S3 bucket used for Terraform state.

Normal infrastructure work does not happen in this directory. Only change bootstrap when the shared Terraform state foundation itself must change.

## Prerequisites

- Terraform 1.14 or later
- AWS credentials for the target account
- Permission to create and configure an S3 bucket

## Normal use

From this directory:

```powershell
terraform init
terraform fmt -check
terraform validate
terraform plan -out=bootstrap.tfplan
terraform apply bootstrap.tfplan
```

The committed `backend.tf` configures the existing S3 backend automatically. Do not run this bootstrap during normal application or environment work.

## One-time initial migration

The state bucket was initially created using local state because an S3 backend cannot use a bucket before that bucket exists. If that initial local state has not yet been migrated, run:

```powershell
terraform init -migrate-state
```

Confirm that `bootstrap/terraform.tfstate` exists in the bucket before removing any local state backup.

After migration, teammates and CI use the committed backend configuration automatically. They run `terraform init` normally and never repeat the migration.

The environment configurations will use separate keys:

```text
dev/terraform.tfstate
prod/terraform.tfstate
```
