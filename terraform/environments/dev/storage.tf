# Shared encryption for retained task logs and dev data.

data "aws_iam_policy_document" "kms" {
  statement {
    actions   = ["kms:*"]
    resources = ["*"]
    principals {
      type        = "AWS"
      identifiers = ["arn:aws:iam::${data.aws_caller_identity.current.account_id}:root"]
    }

  }

  statement {
    actions   = ["kms:Encrypt", "kms:Decrypt", "kms:ReEncrypt*", "kms:GenerateDataKey*", "kms:DescribeKey"]
    resources = ["*"]
    principals {
      type        = "Service"
      identifiers = ["logs.${var.aws_region}.amazonaws.com"]
    }

    condition {
      test     = "ArnLike"
      variable = "kms:EncryptionContext:aws:logs:arn"
      values = [
        "arn:aws:logs:${var.aws_region}:${data.aws_caller_identity.current.account_id}:log-group:/ecs/${local.name}/*",
        "arn:aws:logs:${var.aws_region}:${data.aws_caller_identity.current.account_id}:log-group:/aws/lambda/${local.name}-audit-ingestion",
        "arn:aws:logs:${var.aws_region}:${data.aws_caller_identity.current.account_id}:log-group:/aws/lambda/${local.name}-sign-in-events",
        "arn:aws:logs:${var.aws_region}:${data.aws_caller_identity.current.account_id}:log-group:/aws/vendedlogs/cognito/${local.name}/*",
      ]
    }

  }

  statement {
    actions   = ["kms:Decrypt", "kms:GenerateDataKey"]
    resources = ["*"]

    principals {
      type        = "Service"
      identifiers = ["events.amazonaws.com"]
    }

    condition {
      test     = "StringEquals"
      variable = "aws:SourceAccount"
      values   = [data.aws_caller_identity.current.account_id]
    }
  }

}

resource "aws_kms_key" "main" {
  description             = "Disposable dev encryption key"
  enable_key_rotation     = true
  deletion_window_in_days = 7
  policy                  = data.aws_iam_policy_document.kms.json
}

# Private object storage: the frontend artifacts CloudFront serves. Keyed by name so the bucket keeps its
# state address; the unused engagement-models bucket was removed (force_destroy empties it).

resource "aws_s3_bucket" "private" {
  for_each      = toset(["frontend"])
  bucket        = "${local.name}-${data.aws_caller_identity.current.account_id}-${each.key}"
  force_destroy = true
}

resource "aws_s3_bucket_public_access_block" "private" {
  for_each                = aws_s3_bucket.private
  bucket                  = each.value.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_ownership_controls" "private" {
  for_each = aws_s3_bucket.private
  bucket   = each.value.id
  rule {
    object_ownership = "BucketOwnerEnforced"
  }

}

resource "aws_s3_bucket_versioning" "private" {
  for_each = aws_s3_bucket.private
  bucket   = each.value.id
  versioning_configuration {
    status = "Enabled"
  }

}

resource "aws_s3_bucket_server_side_encryption_configuration" "private" {
  for_each = aws_s3_bucket.private
  bucket   = each.value.id
  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm = "AES256"
    }

    bucket_key_enabled = false
  }

}

# Application audit storage.

resource "aws_dynamodb_table" "audit" {
  name         = "${local.name}-audit"
  billing_mode = "PAY_PER_REQUEST"
  hash_key     = "event_id"
  attribute {
    name = "event_id"
    type = "S"
  }

  dynamic "attribute" {
    for_each = toset(["audit_list_partition", "audit_list_sort", "source_resource_partition", "source_resource_sort"])
    content {
      name = attribute.value
      type = "S"
    }

  }

  global_secondary_index {
    name = "audit-list-by-occurred-at"
    key_schema {
      attribute_name = "audit_list_partition"
      key_type       = "HASH"
    }
    key_schema {
      attribute_name = "audit_list_sort"
      key_type       = "RANGE"
    }
    projection_type = "ALL"
  }

  global_secondary_index {
    name = "audit-by-source-resource"
    key_schema {
      attribute_name = "source_resource_partition"
      key_type       = "HASH"
    }
    key_schema {
      attribute_name = "source_resource_sort"
      key_type       = "RANGE"
    }
    projection_type = "ALL"
  }

  server_side_encryption {
    enabled     = true
    kms_key_arn = aws_kms_key.main.arn
  }

  point_in_time_recovery {
    enabled = true
  }

  deletion_protection_enabled = var.audit_deletion_protection
}

# Audit records are append-only: nobody, whatever their IAM policy, may change or delete one. The writers only
# PutItem (with a condition, so a record is never overwritten), GetItem and Query. PartiQL updates and deletes are
# denied too. Restores (PITR, AWS Backup) make a new table without this policy; see the disaster-recovery page.
resource "aws_dynamodb_resource_policy" "audit" {
  resource_arn = aws_dynamodb_table.audit.arn
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Sid       = "AuditRecordsAreAppendOnly"
      Effect    = "Deny"
      Principal = "*"
      Action    = local.audit_denied_actions
      Resource  = aws_dynamodb_table.audit.arn
    }]
  })
}

locals {
  audit_denied_actions = ["dynamodb:UpdateItem", "dynamodb:DeleteItem", "dynamodb:BatchWriteItem", "dynamodb:PartiQLUpdate", "dynamodb:PartiQLDelete"]
}

# Runtime secret metadata. Values are populated outside Terraform, except the machine client secrets below.

resource "aws_secretsmanager_secret" "database" {
  for_each = {
    for item in setproduct(local.boundaries, ["app", "migrator"]) : "${item[0]}/${item[1]}" => item
  }

  name                    = "${local.name}/database/${each.key}"
  recovery_window_in_days = 0
}

resource "aws_secretsmanager_secret" "runtime" {
  for_each                = toset(concat(["client-machine", "client-crypto", "client-nric-index", "verification", "case-crypto", "outreach-machine", "outreach-audit", "transaction-import-db", "case-machine", "lake-machine"], var.enable_transaction_simulator ? ["core-banking-roster"] : [], var.enable_notetaker ? ["notetaker-transcription", "vexa-admin", "notetaker-vexa-key"] : []))
  name                    = "${local.name}/runtime/${each.key}"
  recovery_window_in_days = 0
}

# Random keys the database-tools image makes once (provision.py on Start, runtime_keys.py on every
# Deploy and Resume, so a key added in a release exists before any task that reads it starts).
locals {
  generated_runtime_keys = ["client-crypto", "client-nric-index", "case-crypto", "verification", "outreach-audit"]
}

# The Cognito client secret, copied from state, where the client resource already keeps it. Task
# definitions refer to this version, not the bare secret, so none starts before it exists. Replacing
# the client rewrites it.
resource "aws_secretsmanager_secret_version" "machine" {
  for_each      = local.terraform_machine_secrets
  secret_id     = aws_secretsmanager_secret.runtime[each.key].id
  secret_string = jsonencode({ client_secret = module.cognito.machine_client_secrets[each.value] })
}

# A placeholder only, so the bank file producer runs before the seed task publishes the roster of
# seeded accounts; until then it writes empty files. Terraform never overwrites it. The import task's
# database login has none: the seed task writes it, and runs fail until then.
resource "aws_secretsmanager_secret_version" "simulator" {
  for_each = var.enable_transaction_simulator ? {
    core-banking-roster = jsonencode({ legalEntityId = var.legal_entity_id, accounts = [] })
  } : {}
  secret_id     = aws_secretsmanager_secret.runtime[each.key].id
  secret_string = each.value
  lifecycle {
    ignore_changes = [secret_string]
  }
}
