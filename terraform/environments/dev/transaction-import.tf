# The transaction import (CoreBankingImportApplication in the Client Management image), with the
# simulator as its bank: every 5 minutes a task pulls the bank's new transactions into Client
# Management's database, then exits. It runs apart from the website tasks, so they hold neither the
# bank credentials nor import load. It logs in as crm_client_importer, whose V12 grants cover only the
# import tables; the seed task gives that role its password. One run imports at a time: a run that
# finds another holding the import lock exits without recording anything.

locals {
  transaction_import = local.simulator
  # The image's unpacked layout, started at the importer rather than the web application.
  transaction_import_command = ["java", "-cp", "/app/BOOT-INF/classes:/app/BOOT-INF/lib/*", "com.scrooge.crm.importer.CoreBankingImportApplication"]
  transaction_import_environment = {
    SPRING_DATASOURCE_URL                          = "jdbc:postgresql://${module.aurora.endpoint}:5432/client_management?${local.jdbc_tls}"
    SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE     = "3"
    CRM_LEGAL_ENTITY_ID                            = "sg"
    CRM_CORE_BANKING_BASE_URL                      = local.simulator_url
    CRM_CORE_BANKING_TOKEN_URI                     = "${local.simulator_url}/oauth/token"
    CRM_CORE_BANKING_ALLOWED_PRIVATE_HTTP_BASE_URL = local.simulator_url
  }
  transaction_import_secrets = var.enable_transaction_simulator ? {
    SPRING_DATASOURCE_USERNAME     = "${aws_secretsmanager_secret.runtime["transaction-import-db"].arn}:username::"
    SPRING_DATASOURCE_PASSWORD     = "${aws_secretsmanager_secret.runtime["transaction-import-db"].arn}:password::"
    CRM_CORE_BANKING_CLIENT_ID     = "${aws_secretsmanager_secret.runtime["core-banking-oauth"].arn}:client_id::"
    CRM_CORE_BANKING_CLIENT_SECRET = "${aws_secretsmanager_secret.runtime["core-banking-oauth"].arn}:client_secret::"
  } : {}
}

resource "aws_cloudwatch_log_group" "transaction_import" {
  for_each          = local.transaction_import
  name              = "/ecs/${local.name}/transaction-import"
  retention_in_days = 30
  kms_key_id        = aws_kms_key.main.arn
}

# It calls no AWS API, so it has no task role; the execution role injects its two secrets.
resource "aws_ecs_task_definition" "transaction_import" {
  for_each                 = local.transaction_import
  family                   = "${local.name}-transaction-import"
  cpu                      = 512
  memory                   = 1024
  network_mode             = "awsvpc"
  requires_compatibilities = ["FARGATE"]
  execution_role_arn       = aws_iam_role.execution.arn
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
        Effect = "Allow", Action = ["iam:PassRole"], Resource = [aws_iam_role.execution.arn]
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
      maximum_retry_attempts = 0
    }
  }
}
