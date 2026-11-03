# The transaction import (CoreBankingImportApplication in the Client Management image), always on: every
# 5 minutes a task imports the new transaction files (the demo seed's history files, and the synthetic
# bank's when enable_transaction_simulator is on; bank-files.tf) into Client Management's database, one import run per file, then exits. It runs apart
# from the website tasks, so they hold neither access to the bank's files nor import load. It logs in as
# crm_client_importer, whose V12 grants cover only the import tables; the seed task gives that role its
# password. One run imports at a time: a run that finds another holding the import lock exits without
# recording anything, so files are only moved while the lock is held.

locals {
  transaction_import = local.bank_files
  # The image's unpacked layout, started at the importer rather than the web application.
  transaction_import_command = ["java", "-cp", "/app/BOOT-INF/classes:/app/BOOT-INF/lib/*", "com.scrooge.crm.importer.CoreBankingImportApplication"]
  transaction_import_environment = merge(local.valkey_environment, {
    SPRING_DATASOURCE_URL                      = "jdbc:postgresql://${module.aurora.endpoint}:5432/client_management?${local.jdbc_tls}"
    SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE = "3"
    CRM_LEGAL_ENTITY_ID                        = var.legal_entity_id
    CRM_TRANSACTION_IMPORT_SOURCE              = "files"
    CRM_BANK_FILES_STORE                       = "s3"
    CRM_BANK_FILES_BUCKET                      = local.bank_files_bucket
    AWS_REGION                                 = var.aws_region
  })
  transaction_import_secrets = {
    SPRING_DATASOURCE_USERNAME = "${aws_secretsmanager_secret.runtime["transaction-import-db"].arn}:username::"
    SPRING_DATASOURCE_PASSWORD = "${aws_secretsmanager_secret.runtime["transaction-import-db"].arn}:password::"
  }
  # What a run may do to the bank's files, by key prefix. It claims a file by copying it from inbound/
  # to processing/<runId>/ and deleting the original, then copies it to processed/ or failed/ (with a
  # .result.json), or back to inbound/ to be tried again. Listing is limited to the two prefixes a run
  # looks in, so it must always list with a prefix.
  transaction_import_list_prefixes = ["inbound/", "processing/"]
  transaction_import_object_access = {
    "s3:GetObject"    = ["inbound/", "processing/"]
    "s3:PutObject"    = ["inbound/", "processing/", "processed/", "failed/"]
    "s3:DeleteObject" = ["inbound/", "processing/"]
  }
}

resource "aws_cloudwatch_log_group" "transaction_import" {
  for_each          = local.transaction_import
  name              = "/ecs/${local.name}/transaction-import"
  retention_in_days = 30
  kms_key_id        = aws_kms_key.main.arn
}

resource "aws_iam_role" "transaction_import" {
  for_each           = local.transaction_import
  name               = "${local.name}-transaction-import"
  assume_role_policy = data.aws_iam_policy_document.tasks.json
}

resource "aws_iam_role_policy" "transaction_import" {
  for_each = local.transaction_import
  role     = aws_iam_role.transaction_import["enabled"].id
  policy = jsonencode({
    Version = "2012-10-17", Statement = concat(
      [{
        Effect    = "Allow", Action = ["s3:ListBucket"], Resource = [local.bank_files_arn]
        Condition = { StringLike = { "s3:prefix" = [for prefix in local.transaction_import_list_prefixes : "${prefix}*"] } }
      }],
      [for action, prefixes in local.transaction_import_object_access : {
        Effect = "Allow", Action = [action], Resource = [for prefix in prefixes : "${local.bank_files_arn}/${prefix}*"]
      }],
      # Reading and copying SSE-KMS objects.
      [{ Effect = "Allow", Action = ["kms:Decrypt", "kms:GenerateDataKey"], Resource = [aws_kms_key.main.arn] }],
    )
  })
}

# The execution role injects its database login; the task role reaches the bank's files.
resource "aws_ecs_task_definition" "transaction_import" {
  for_each                 = local.transaction_import
  family                   = "${local.name}-transaction-import"
  cpu                      = 512
  memory                   = 1024
  network_mode             = "awsvpc"
  requires_compatibilities = ["FARGATE"]
  execution_role_arn       = aws_iam_role.execution.arn
  task_role_arn            = aws_iam_role.transaction_import["enabled"].arn
  container_definitions = jsonencode([{
    name        = "transaction-import"
    image       = "${data.aws_ecr_repository.service["client-management"].repository_url}:${lookup(var.service_image_tags, "client-management", "unpublished")}"
    essential   = true
    entryPoint  = local.transaction_import_command
    environment = [for name, value in local.transaction_import_environment : { name = name, value = value }]
    secrets     = [for name, from in local.transaction_import_secrets : { name = name, valueFrom = from }]
    logConfiguration = {
      logDriver = "awslogs", options = {
        awslogs-group = aws_cloudwatch_log_group.transaction_import["enabled"].name, awslogs-region = var.aws_region, awslogs-stream-prefix = "import"
      }
    }
  }])
}

resource "aws_iam_role" "transaction_import_schedule" {
  for_each = local.transaction_import
  name     = "${local.name}-transaction-import-schedule"
  assume_role_policy = jsonencode({
    Version = "2012-10-17", Statement = [{
      Effect    = "Allow", Principal = { Service = "scheduler.amazonaws.com" }, Action = "sts:AssumeRole"
      Condition = { StringEquals = { "aws:SourceAccount" = data.aws_caller_identity.current.account_id } }
    }]
  })
}

resource "aws_iam_role_policy" "transaction_import_schedule" {
  for_each = local.transaction_import
  role     = aws_iam_role.transaction_import_schedule["enabled"].id
  policy = jsonencode({
    Version = "2012-10-17", Statement = [
      {
        Effect    = "Allow", Action = ["ecs:RunTask"]
        Resource  = ["${aws_ecs_task_definition.transaction_import["enabled"].arn_without_revision}:*"]
        Condition = { ArnEquals = { "ecs:cluster" = aws_ecs_cluster.main.arn } }
      },
      {
        Effect = "Allow", Action = ["iam:PassRole"], Resource = [aws_iam_role.execution.arn, aws_iam_role.transaction_import["enabled"].arn]
      },
    ]
  })
}

# Off while dev is paused or Start is still setting up. Each run is a new task that takes about a
# minute to start, so runs are minutes apart, not seconds.
resource "aws_scheduler_schedule" "transaction_import" {
  for_each            = local.transaction_import
  name                = "${local.name}-transaction-import"
  schedule_expression = "rate(5 minutes)"
  state               = var.start_services && !var.paused ? "ENABLED" : "DISABLED"
  flexible_time_window {
    mode = "OFF"
  }

  target {
    arn      = aws_ecs_cluster.main.arn
    role_arn = aws_iam_role.transaction_import_schedule["enabled"].arn
    ecs_parameters {
      task_definition_arn = aws_ecs_task_definition.transaction_import["enabled"].arn
      launch_type         = "FARGATE"
      platform_version    = "1.4.0"
      network_configuration {
        subnets          = module.network.application_subnet_ids
        security_groups  = [aws_security_group.application.id]
        assign_public_ip = false
      }
    }

    retry_policy {
      maximum_retry_attempts       = 2
      maximum_event_age_in_seconds = local.schedule_max_event_age["transaction-import"]
    }

    dead_letter_config {
      arn = aws_sqs_queue.schedule_dead_letter.arn
    }
  }
}
