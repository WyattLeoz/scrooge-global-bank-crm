# The bank's transaction files. The bucket and the scheduled import task (transaction-import.tf) always
# exist: the demo seed drops each Agent's history here as inbound/demo-history_<agent>_<date>.csv, and
# the import task imports each file as its own run. Only the synthetic bank is behind
# enable_transaction_simulator: it (the simulator image's files.py) drops a CSV file for each 15-minute
# window into inbound/, with transactions only for the seeded demo accounts, whose IDs the seed task
# writes to roster/core-banking-roster.json in this bucket (an object, not a secret: with ~100 Agents
# the roster outgrows a secret's 64 KB).
#
# Prefixes: inbound/ (dropped by the bank), processing/<runId>/ (claimed by a run), processed/<yyyy>/<MM>/<dd>/
# and failed/<yyyy>/<MM>/<dd>/ (finished, with a <name>.result.json next to a failed or skipped file), and
# produced/<name> (the bank's own marker that it has sent a window, which the importer never sees), and
# roster/ (the seed's list of demo accounts for the producer, which the importer never sees either).
# inbound/ and processing/ never expire. The CRM's S3 traffic goes through its network's S3 gateway
# endpoint; the simulator sends from the bank's own network (bank-network.tf).

locals {
  # Always one; keyed "enabled" so the addresses are the ones these resources had while the switch
  # created them.
  bank_files                = { enabled = true }
  bank_file_producer        = var.enable_transaction_simulator ? { enabled = true } : {}
  bank_files_bucket         = "${local.name}-${data.aws_caller_identity.current.account_id}-bank-files"
  bank_files_arn            = "arn:aws:s3:::${local.bank_files_bucket}"
  bank_files_retention_days = 30 # The same as import runs.
  # The producer looks back about 2¼ hours for windows it has not sent yet.
  bank_files_marker_days = 2
  bank_roster_key        = "roster/core-banking-roster.json"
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
# so it may only drop objects: it cannot list, read, move or delete them. The one object it reads is the
# roster. Until the seed has written it the producer fails and sends nothing; the next run after the
# seed backfills the windows it missed.

data "aws_ecr_repository" "core_banking_simulator" {
  for_each = local.bank_file_producer
  name     = "${var.project_name}/core-banking-simulator"
}

# Kept from the HTTP simulator, which ran the same image; the producer logs under the files/ prefix.
resource "aws_cloudwatch_log_group" "simulator" {
  for_each          = local.bank_file_producer
  name              = "/ecs/${local.name}/core-banking-simulator"
  retention_in_days = 30
  kms_key_id        = aws_kms_key.main.arn
}

resource "aws_iam_role" "bank_file_producer" {
  for_each           = local.bank_file_producer
  name               = "${local.name}-bank-file-producer"
  assume_role_policy = data.aws_iam_policy_document.tasks.json
}

resource "aws_iam_role_policy" "bank_file_producer" {
  for_each = local.bank_file_producer
  role     = aws_iam_role.bank_file_producer["enabled"].id
  policy = jsonencode({
    Version = "2012-10-17", Statement = [
      { Effect = "Allow", Action = ["s3:PutObject"], Resource = ["${local.bank_files_arn}/inbound/*", "${local.bank_files_arn}/produced/*"] },
      { Effect = "Allow", Action = ["s3:GetObject"], Resource = ["${local.bank_files_arn}/${local.bank_roster_key}"] },
      # Writing an SSE-KMS object needs a data key, and reading the roster a decrypt.
      { Effect = "Allow", Action = ["kms:Decrypt", "kms:GenerateDataKey"], Resource = [aws_kms_key.main.arn] },
    ]
  })
}

# The bank's own execution role: ECS pulls its image and ships its log with it, and nothing else. It
# does not share the CRM's, which can read the CRM's database and runtime secrets.
resource "aws_iam_role" "bank_file_producer_execution" {
  for_each           = local.bank_file_producer
  name               = "${local.name}-bank-file-producer-execution"
  assume_role_policy = data.aws_iam_policy_document.tasks.json
}

resource "aws_iam_role_policy_attachment" "bank_file_producer_execution" {
  for_each   = local.bank_file_producer
  role       = aws_iam_role.bank_file_producer_execution["enabled"].name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AmazonECSTaskExecutionRolePolicy"
}

resource "aws_ecs_task_definition" "bank_file_producer" {
  for_each                 = local.bank_file_producer
  family                   = "${local.name}-bank-file-producer"
  cpu                      = 256
  memory                   = 512
  network_mode             = "awsvpc"
  requires_compatibilities = ["FARGATE"]
  execution_role_arn       = aws_iam_role.bank_file_producer_execution["enabled"].arn
  task_role_arn            = aws_iam_role.bank_file_producer["enabled"].arn
  container_definitions = jsonencode([{
    name       = "bank-file-producer"
    image      = "${data.aws_ecr_repository.core_banking_simulator["enabled"].repository_url}:${local.simulator_image_tag}"
    essential  = true
    entryPoint = ["python", "-u", "files.py", "--once"]
    environment = [
      { name = "BANK_FILES_BUCKET", value = local.bank_files_bucket },
      { name = "DEMO_ROSTER_KEY", value = local.bank_roster_key },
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
  for_each = local.bank_file_producer
  name     = "${local.name}-bank-file-producer-schedule"
  assume_role_policy = jsonencode({
    Version = "2012-10-17", Statement = [{
      Effect    = "Allow", Principal = { Service = "scheduler.amazonaws.com" }, Action = "sts:AssumeRole"
      Condition = { StringEquals = { "aws:SourceAccount" = data.aws_caller_identity.current.account_id } }
    }]
  })
}

resource "aws_iam_role_policy" "bank_file_producer_schedule" {
  for_each = local.bank_file_producer
  role     = aws_iam_role.bank_file_producer_schedule["enabled"].id
  policy = jsonencode({
    Version = "2012-10-17", Statement = [
      {
        Effect    = "Allow", Action = ["ecs:RunTask"]
        Resource  = ["${aws_ecs_task_definition.bank_file_producer["enabled"].arn_without_revision}:*"]
        Condition = { ArnEquals = { "ecs:cluster" = aws_ecs_cluster.main.arn } }
      },
      {
        Effect = "Allow", Action = ["iam:PassRole"], Resource = [aws_iam_role.bank_file_producer_execution["enabled"].arn, aws_iam_role.bank_file_producer["enabled"].arn]
      },
    ]
  })
}

# One run a minute after each 15-minute window closes (UTC), so a window's file lands a few minutes
# after it ends. Off while dev is paused or still starting: the CRM it sends to is not running then.
resource "aws_scheduler_schedule" "bank_file_producer" {
  for_each            = local.bank_file_producer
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
      # The bank's own network (bank-network.tf), outside the CRM's VPC.
      network_configuration {
        subnets          = [for subnet in aws_subnet.bank : subnet.id]
        security_groups  = [aws_security_group.bank_simulator["enabled"].id]
        assign_public_ip = true
      }
    }

    retry_policy {
      maximum_retry_attempts       = 2
      maximum_event_age_in_seconds = local.schedule_max_event_age["bank-file-producer"]
    }

    dead_letter_config {
      arn = aws_sqs_queue.schedule_dead_letter.arn
    }
  }
}

# The seed task gives the import task its database login, drops each Agent's demo history file into
# inbound/ and, with the synthetic bank, writes the roster object. It may only add demo-history_ files,
# write the roster and list where an earlier history file may still wait (inbound/ and
# processing/<runId>/), never read or delete.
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
        Effect = "Allow", Action = ["secretsmanager:DescribeSecret", "secretsmanager:GetSecretValue", "secretsmanager:PutSecretValue"], Resource = [aws_secretsmanager_secret.runtime["transaction-import-db"].arn]
      },
      {
        Effect = "Allow", Action = ["kms:Decrypt", "kms:GenerateDataKey"], Resource = [aws_kms_key.main.arn]
      },
      {
        Effect = "Allow", Action = ["s3:PutObject"], Resource = concat(["${local.bank_files_arn}/inbound/demo-history_*"], var.enable_transaction_simulator ? ["${local.bank_files_arn}/${local.bank_roster_key}"] : [])
      },
      {
        Effect    = "Allow", Action = ["s3:ListBucket"], Resource = [local.bank_files_arn]
        Condition = { StringLike = { "s3:prefix" = ["inbound/demo-history_*", "processing/*"] } }
      }
    ]
  })
}
