# AWS Backup: every 12 hours, the Aurora cluster, the audit table and the documents bucket are backed up to a
# vault in this region. With var.enable_cross_region_backup, each recovery point is also copied to a vault in
# var.backup_region; that is off here, because the account's service control policy allows only
# ap-southeast-1, so nothing covers losing the region (docs/cloud/disaster-recovery.md). Aurora's own automated
# backups (point-in-time restore, var.aurora_backup_retention_days) and the audit table's PITR cover mistakes
# inside the region.
#
# Both vaults use var.backup_force_destroy, so destroying dev deletes their recovery points too.

locals {
  backup_copy_days = 7
  backup_resources = {
    aurora    = module.aurora.cluster_arn
    audit     = aws_dynamodb_table.audit.arn
    documents = aws_s3_bucket.documents.arn
  }
}

resource "aws_backup_vault" "main" {
  name          = "${local.name}-backup"
  kms_key_arn   = aws_kms_key.main.arn
  force_destroy = var.backup_force_destroy
}

# The copies' own key in the backup region: a copy cannot use a key from the region it left.
resource "aws_kms_key" "backup_copy" {
  count                   = var.enable_cross_region_backup ? 1 : 0
  region                  = var.backup_region
  description             = "Dev backup copies in the disaster-recovery region"
  enable_key_rotation     = true
  deletion_window_in_days = 7
}

resource "aws_backup_vault" "copy" {
  count         = var.enable_cross_region_backup ? 1 : 0
  region        = var.backup_region
  name          = "${local.name}-backup-copy"
  kms_key_arn   = aws_kms_key.backup_copy[0].arn
  force_destroy = var.backup_force_destroy
}

resource "aws_backup_plan" "main" {
  name = "${local.name}-backup"

  rule {
    rule_name         = "every-12-hours"
    target_vault_name = aws_backup_vault.main.name
    schedule          = "cron(0 0/12 * * ? *)"
    start_window      = 60
    completion_window = 360

    lifecycle {
      delete_after = local.backup_copy_days
    }

    dynamic "copy_action" {
      for_each = aws_backup_vault.copy
      content {
        destination_vault_arn = copy_action.value.arn
        lifecycle {
          delete_after = local.backup_copy_days
        }
      }
    }
  }
}

data "aws_iam_policy_document" "backup_trust" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["backup.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "backup" {
  name               = "${local.name}-backup"
  assume_role_policy = data.aws_iam_policy_document.backup_trust.json
}

resource "aws_iam_role_policy_attachment" "backup" {
  for_each = toset([
    "arn:aws:iam::aws:policy/service-role/AWSBackupServiceRolePolicyForBackup",
    "arn:aws:iam::aws:policy/service-role/AWSBackupServiceRolePolicyForRestores",
    "arn:aws:iam::aws:policy/AWSBackupServiceRolePolicyForS3Backup",
    "arn:aws:iam::aws:policy/AWSBackupServiceRolePolicyForS3Restore",
  ])
  role       = aws_iam_role.backup.name
  policy_arn = each.value
}

# The cluster, table and bucket are encrypted with the main key, and the copies with the backup region's key.
resource "aws_iam_role_policy" "backup_keys" {
  role = aws_iam_role.backup.id
  policy = jsonencode({
    Version = "2012-10-17", Statement = [{
      Effect   = "Allow"
      Action   = ["kms:Decrypt", "kms:Encrypt", "kms:ReEncrypt*", "kms:GenerateDataKey*", "kms:DescribeKey", "kms:CreateGrant"]
      Resource = concat([aws_kms_key.main.arn], aws_kms_key.backup_copy[*].arn)
    }]
  })
}

resource "aws_backup_selection" "main" {
  name         = "${local.name}-backup"
  plan_id      = aws_backup_plan.main.id
  iam_role_arn = aws_iam_role.backup.arn
  resources    = values(local.backup_resources)
}
