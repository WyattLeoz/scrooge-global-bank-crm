# The synthetic bank's transaction files, off unless enable_transaction_simulator. The bank (the
# simulator image's files.py) drops a CSV file for each 15-minute window into this bucket's inbound/
# prefix, and the scheduled import task (transaction-import.tf) imports each file as its own run. It
# emits transactions only for the seeded demo accounts, whose IDs the seed task publishes to the
# core-banking-roster secret.
#
# Prefixes: inbound/ (dropped by the bank), processing/<runId>/ (claimed by a run), processed/<yyyy>/<MM>/<dd>/
# and failed/<yyyy>/<MM>/<dd>/ (finished, with a <name>.result.json next to a failed or skipped file), and
# produced/<name> (the bank's own marker that it has sent a window, which the importer never sees).
# inbound/ and processing/ never expire. S3 traffic goes through the network's S3 gateway endpoint.

locals {
  bank_files                = var.enable_transaction_simulator ? { enabled = true } : {}
  bank_files_bucket         = "${local.name}-${data.aws_caller_identity.current.account_id}-bank-files"
  bank_files_arn            = "arn:aws:s3:::${local.bank_files_bucket}"
  bank_files_retention_days = 30 # The same as import runs.
  # The producer looks back about 2¼ hours for windows it has not sent yet.
  bank_files_marker_days = 2
  simulator_secrets      = var.enable_transaction_simulator ? [for name in ["core-banking-roster", "transaction-import-db"] : aws_secretsmanager_secret.runtime[name].arn] : []
}

resource "aws_s3_bucket" "bank_files" {
  for_each      = local.bank_files
  bucket        = local.bank_files_bucket
  force_destroy = true
}

resource "aws_s3_bucket_public_access_block" "bank_files" {
  for_each                = local.bank_files
  bucket                  = aws_s3_bucket.bank_files["enabled"].id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_ownership_controls" "bank_files" {
  for_each = local.bank_files
  bucket   = aws_s3_bucket.bank_files["enabled"].id
  rule {
    object_ownership = "BucketOwnerEnforced"
  }

}

resource "aws_s3_bucket_server_side_encryption_configuration" "bank_files" {
  for_each = local.bank_files
  bucket   = aws_s3_bucket.bank_files["enabled"].id
  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm     = "aws:kms"
      kms_master_key_id = aws_kms_key.main.arn
    }

    bucket_key_enabled = true
  }

}

# Files not yet imported never expire. There is no versioning: the import run in the database is the
# record of what a file held.
resource "aws_s3_bucket_lifecycle_configuration" "bank_files" {
  for_each = local.bank_files
  bucket   = aws_s3_bucket.bank_files["enabled"].id
  dynamic "rule" {
    for_each = toset(["processed", "failed"])
    content {
      id     = "expire-${rule.value}"
      status = "Enabled"
      filter {
        prefix = "${rule.value}/"
      }

      expiration {
        days = local.bank_files_retention_days
      }

    }

  }

  rule {
    id     = "expire-produced"
    status = "Enabled"
    filter {
      prefix = "produced/"
    }

    expiration {
      days = local.bank_files_marker_days
    }

  }

  rule {
    id     = "abort-incomplete-uploads"
    status = "Enabled"
    filter {}
    abort_incomplete_multipart_upload {
      days_after_initiation = 1
    }

  }

}

data "aws_iam_policy_document" "bank_files" {
  for_each = local.bank_files
  statement {
    sid       = "HttpsOnly"
    effect    = "Deny"
    actions   = ["s3:*"]
    resources = [local.bank_files_arn, "${local.bank_files_arn}/*"]
    principals {
      type        = "*"
      identifiers = ["*"]
    }

    condition {
      test     = "Bool"
      variable = "aws:SecureTransport"
      values   = ["false"]
    }

  }

}

resource "aws_s3_bucket_policy" "bank_files" {
  for_each   = local.bank_files
  bucket     = aws_s3_bucket.bank_files["enabled"].id
  policy     = data.aws_iam_policy_document.bank_files["enabled"].json
  depends_on = [aws_s3_bucket_public_access_block.bank_files]
}

# The producer: the simulator image runs files.py once per schedule. For the last closed window, and
# any recent one it has not sent, it first writes the marker produced/<name>, then inbound/<name>, both
# only if absent, so a window is sent once even after the importer has moved its file. It is the bank,
# so it may only drop objects: it cannot list, read, move or delete them.

data "aws_ecr_repository" "core_banking_simulator" {
  for_each = local.bank_files
  name     = "${var.project_name}/core-banking-simulator"
}

# Kept from the HTTP simulator, which ran the same image; the producer logs under the files/ prefix.
resource "aws_cloudwatch_log_group" "simulator" {
  for_each          = local.bank_files
  name              = "/ecs/${local.name}/core-banking-simulator"
  retention_in_days = 30
  kms_key_id        = aws_kms_key.main.arn
}

resource "aws_iam_role" "bank_file_producer" {
  for_each           = local.bank_files
  name               = "${local.name}-bank-file-producer"
  assume_role_policy = data.aws_iam_policy_document.tasks.json
}

resource "aws_iam_role_policy" "bank_file_producer" {
  for_each = local.bank_files
  role     = aws_iam_role.bank_file_producer["enabled"].id
  policy = jsonencode({
    Version = "2012-10-17", Statement = [
      { Effect = "Allow", Action = ["s3:PutObject"], Resource = ["${local.bank_files_arn}/inbound/*", "${local.bank_files_arn}/produced/*"] },
      # Writing an SSE-KMS object needs a data key; the producer never reads one back.
      { Effect = "Allow", Action = ["kms:GenerateDataKey"], Resource = [aws_kms_key.main.arn] },
      { Effect = "Allow", Action = ["secretsmanager:GetSecretValue"], Resource = [aws_secretsmanager_secret.runtime["core-banking-roster"].arn] },
    ]
  })
}

resource "aws_ecs_task_definition" "bank_file_producer" {
  for_each                 = local.bank_files
  family                   = "${local.name}-bank-file-producer"
  cpu                      = 256
  memory                   = 512
  network_mode             = "awsvpc"
  requires_compatibilities = ["FARGATE"]
  execution_role_arn       = aws_iam_role.execution.arn
  task_role_arn            = aws_iam_role.bank_file_producer["enabled"].arn
  container_definitions = jsonencode([{
    name       = "bank-file-producer"
    image      = "${data.aws_ecr_repository.core_banking_simulator["enabled"].repository_url}:${local.simulator_image_tag}"
    essential  = true
    entryPoint = ["python", "-u", "files.py", "--once"]
    environment = [
      { name = "BANK_FILES_BUCKET", value = local.bank_files_bucket },
      { name = "DEMO_ROSTER_SECRET_ID", value = aws_secretsmanager_secret.runtime["core-banking-roster"].arn },
      { name = "AWS_REGION", value = var.aws_region },
    ]
    logConfiguration = {
      logDriver = "awslogs", options = {
        awslogs-group = aws_cloudwatch_log_group.simulator["enabled"].name, awslogs-region = var.aws_region, awslogs-stream-prefix = "files"
      }
    }
  }])
}

resource "aws_iam_role" "bank_file_producer_schedule" {
  for_each = local.bank_files
  name     = "${local.name}-bank-file-producer-schedule"
  assume_role_policy = jsonencode({
    Version = "2012-10-17", Statement = [{
      Effect    = "Allow", Principal = { Service = "scheduler.amazonaws.com" }, Action = "sts:AssumeRole"
      Condition = { StringEquals = { "aws:SourceAccount" = data.aws_caller_identity.current.account_id } }
    }]
  })
}

resource "aws_iam_role_policy" "bank_file_producer_schedule" {
  for_each = local.bank_files
  role     = aws_iam_role.bank_file_producer_schedule["enabled"].id
  policy = jsonencode({
    Version = "2012-10-17", Statement = [
      {
        Effect    = "Allow", Action = ["ecs:RunTask"]
        Resource  = ["${aws_ecs_task_definition.bank_file_producer["enabled"].arn_without_revision}:*"]
        Condition = { ArnEquals = { "ecs:cluster" = aws_ecs_cluster.main.arn } }
      },
      {
        Effect = "Allow", Action = ["iam:PassRole"], Resource = [aws_iam_role.execution.arn, aws_iam_role.bank_file_producer["enabled"].arn]
      },
    ]
  })
}

# One run a minute after each 15-minute window closes (UTC), so a window's file lands a few minutes
# after it ends. Off while dev is paused (no NAT for the roster secret, ECR or logs) or still starting.
resource "aws_scheduler_schedule" "bank_file_producer" {
  for_each            = local.bank_files
  name                = "${local.name}-bank-file-producer"
  schedule_expression = "cron(1/15 * * * ? *)"
  state               = var.start_services && !var.paused ? "ENABLED" : "DISABLED"
  flexible_time_window {
    mode = "OFF"
  }

  target {
    arn      = aws_ecs_cluster.main.arn
    role_arn = aws_iam_role.bank_file_producer_schedule["enabled"].arn
    ecs_parameters {
      task_definition_arn = aws_ecs_task_definition.bank_file_producer["enabled"].arn
      launch_type         = "FARGATE"
      platform_version    = "1.4.0"
      network_configuration {
        subnets          = module.network.application_subnet_ids
        security_groups  = [aws_security_group.application.id]
        assign_public_ip = false
      }
    }

    retry_policy {
      maximum_retry_attempts = 0
    }
  }
}

# The seed task writes the roster and gives the import task its database login. Without the bank
# files it keeps its execution role only.
resource "aws_iam_role" "seed_demo" {
  for_each           = local.bank_files
  name               = "${local.name}-seed-demo"
  assume_role_policy = data.aws_iam_policy_document.tasks.json
}

resource "aws_iam_role_policy" "seed_demo" {
  for_each = local.bank_files
  role     = aws_iam_role.seed_demo["enabled"].id
  policy = jsonencode({
    Version = "2012-10-17", Statement = [
      {
        Effect = "Allow", Action = ["secretsmanager:DescribeSecret", "secretsmanager:GetSecretValue", "secretsmanager:PutSecretValue"], Resource = local.simulator_secrets
      },
      {
        Effect = "Allow", Action = ["kms:Decrypt", "kms:GenerateDataKey"], Resource = [aws_kms_key.main.arn]
      }
    ]
  })
}
