# The data lake (services/lake-exporter), off unless enable_lake. Every 15 minutes a task reads the
# service databases through a read-only login granted only the exported columns, replaces identifiers
# with keyed tokens and writes Iceberg tables to an S3 Tables bucket that Athena can query. The setup
# task, run by the delivery runner after migrations, makes that login and the token key.

locals {
  lake = var.enable_lake ? { enabled = true } : {}
  # The export only reads, so it reads from the reader endpoint and leaves the writer to the services. It sees
  # writes up to replica lag later, which its 10-minute overlap covers. Setup makes the login, so it needs the writer.
  lake_database_hosts = { setup = module.aurora.endpoint, export = module.aurora.reader_endpoint }
  # The agent and the exporter record their actions in the central audit log (lake_exporter/audit.py).
  lake_audit_environment = [
    { name = "LAKE_AUDIT_EVENT_BUS", value = aws_cloudwatch_event_bus.main.name },
    { name = "LAKE_LEGAL_ENTITY_ID", value = "sg" },
  ]
  # As the lake and nothing else.
  lake_audit_statement = {
    Effect    = "Allow", Action = ["events:PutEvents"], Resource = [aws_cloudwatch_event_bus.main.arn]
    Condition = { StringEquals = { "events:source" = "crm.lake-exporter", "events:detail-type" = "CRM Audit Event" } }
  }
}

data "aws_ecr_repository" "lake" {
  for_each = local.lake
  name     = "${var.project_name}/lake-exporter"
}

resource "aws_s3tables_table_bucket" "lake" {
  for_each = local.lake
  name     = "${local.name}-lake"
  # Disposable with the environment, like its databases.
  force_destroy = true
}

resource "aws_s3tables_namespace" "crm" {
  for_each         = local.lake
  namespace        = "crm"
  table_bucket_arn = aws_s3tables_table_bucket.lake["enabled"].arn
}

# Athena and Glue see every table bucket in the account through this one catalog, with access
# decided by IAM alone (no Lake Formation grants), as AWS's S3 Tables integration guide sets it up.
resource "aws_glue_catalog" "s3tables" {
  for_each                              = local.lake
  name                                  = "s3tablescatalog"
  allow_full_table_external_data_access = "True"
  federated_catalog {
    identifier      = "arn:aws:s3tables:${var.aws_region}:${data.aws_caller_identity.current.account_id}:bucket/*"
    connection_name = "aws:s3tables"
  }

  create_database_default_permissions {
    permissions = ["ALL"]
    principal {
      data_lake_principal_identifier = "IAM_ALLOWED_PRINCIPALS"
    }
  }

  create_table_default_permissions {
    permissions = ["ALL"]
    principal {
      data_lake_principal_identifier = "IAM_ALLOWED_PRINCIPALS"
    }
  }

  depends_on = [aws_s3tables_namespace.crm]
}

# Query with: SELECT ... FROM "s3tablescatalog/scrooge-crm-dev-lake"."crm"."cases". Results are kept by
# Athena itself, and a query that would scan more than 1 GB is stopped.
resource "aws_athena_workgroup" "lake" {
  for_each      = local.lake
  name          = "${local.name}-lake"
  force_destroy = true
  configuration {
    enforce_workgroup_configuration    = true
    bytes_scanned_cutoff_per_query     = 1073741824
    publish_cloudwatch_metrics_enabled = true
    engine_version {
      selected_engine_version = "Athena engine version 3"
    }

    managed_query_results_configuration {
      enabled = true
    }

  }

}

resource "aws_secretsmanager_secret" "lake" {
  for_each                = var.enable_lake ? toset(["reader", "token-key"]) : toset([])
  name                    = "${local.name}/lake/${each.key}"
  recovery_window_in_days = 0
}

resource "aws_cloudwatch_log_group" "lake" {
  for_each          = local.lake
  name              = "/ecs/${local.name}/lake-exporter"
  retention_in_days = 30
  kms_key_id        = aws_kms_key.main.arn
}

# The exporter's own role: tables in the lake bucket and its audit events, nothing else.
resource "aws_iam_role" "lake_export" {
  for_each           = local.lake
  name               = "${local.name}-lake-export"
  assume_role_policy = data.aws_iam_policy_document.tasks.json
}

resource "aws_iam_role_policy" "lake_export" {
  for_each = local.lake
  role     = aws_iam_role.lake_export["enabled"].id
  policy = jsonencode({
    Version = "2012-10-17", Statement = [{
      Effect = "Allow"
      Action = [
        "s3tables:GetTableBucket", "s3tables:ListNamespaces", "s3tables:GetNamespace", "s3tables:CreateNamespace",
        "s3tables:ListTables", "s3tables:GetTable", "s3tables:CreateTable", "s3tables:GetTableMetadataLocation",
        "s3tables:UpdateTableMetadataLocation", "s3tables:GetTableData", "s3tables:PutTableData"
      ]
      Resource = [aws_s3tables_table_bucket.lake["enabled"].arn, "${aws_s3tables_table_bucket.lake["enabled"].arn}/table/*"]
      },
      local.lake_audit_statement, # one LAKE_EXPORT_RUN per run
    ]
  })
}

# The setup task's role: write the two lake secrets, nothing else. It logs in to Aurora as the
# administrator through the execution role's secret injection, as database provisioning does.
resource "aws_iam_role" "lake_setup" {
  for_each           = local.lake
  name               = "${local.name}-lake-setup"
  assume_role_policy = data.aws_iam_policy_document.tasks.json
}

resource "aws_iam_role_policy" "lake_setup" {
  for_each = local.lake
  role     = aws_iam_role.lake_setup["enabled"].id
  policy = jsonencode({
    Version = "2012-10-17", Statement = [{
      Effect   = "Allow"
      Action   = ["secretsmanager:DescribeSecret", "secretsmanager:GetSecretValue", "secretsmanager:PutSecretValue"]
      Resource = [for secret in aws_secretsmanager_secret.lake : secret.arn]
    }]
  })
}

resource "aws_iam_role_policy" "execution_lake" {
  for_each = local.lake
  role     = aws_iam_role.execution.id
  policy = jsonencode({
    Version = "2012-10-17", Statement = [{
      Effect = "Allow", Action = ["secretsmanager:GetSecretValue"], Resource = [for secret in aws_secretsmanager_secret.lake : secret.arn]
    }]
  })
}

resource "aws_ecs_task_definition" "lake_setup" {
  for_each                 = local.lake
  family                   = "${local.name}-lake-setup"
  cpu                      = 256
  memory                   = 512
  network_mode             = "awsvpc"
  requires_compatibilities = ["FARGATE"]
  execution_role_arn       = aws_iam_role.execution.arn
  task_role_arn            = aws_iam_role.lake_setup["enabled"].arn
  container_definitions = jsonencode([{
    name      = "lake-setup"
    image     = "${data.aws_ecr_repository.lake["enabled"].repository_url}:${lookup(var.service_image_tags, "lake-exporter", "unpublished")}"
    essential = true
    command   = ["setup"]
    environment = [
      { name = "AWS_REGION", value = var.aws_region },
      { name = "DB_HOST", value = local.lake_database_hosts.setup },
      { name = "DB_SSLMODE", value = "verify-full" },
      { name = "LAKE_READER_SECRET_ARN", value = aws_secretsmanager_secret.lake["reader"].arn },
      { name = "LAKE_TOKEN_KEY_SECRET_ARN", value = aws_secretsmanager_secret.lake["token-key"].arn },
    ]
    secrets = [for field in ["username", "password"] : {
      name = "ADMIN_${upper(field)}", valueFrom = "${module.aurora.master_secret_arn}:${field}::"
    }]
    logConfiguration = {
      logDriver = "awslogs", options = {
        awslogs-group = aws_cloudwatch_log_group.lake["enabled"].name, awslogs-region = var.aws_region, awslogs-stream-prefix = "setup"
      }
    }
  }])
}

resource "aws_ecs_task_definition" "lake_export" {
  for_each                 = local.lake
  family                   = "${local.name}-lake-export"
  cpu                      = 512
  memory                   = 1024
  network_mode             = "awsvpc"
  requires_compatibilities = ["FARGATE"]
  execution_role_arn       = aws_iam_role.execution.arn
  task_role_arn            = aws_iam_role.lake_export["enabled"].arn
  container_definitions = jsonencode([{
    name      = "lake-export"
    image     = "${data.aws_ecr_repository.lake["enabled"].repository_url}:${lookup(var.service_image_tags, "lake-exporter", "unpublished")}"
    essential = true
    command   = ["export"]
    environment = concat([
      { name = "AWS_REGION", value = var.aws_region },
      { name = "LAKE_DB_HOST", value = local.lake_database_hosts.export },
      { name = "LAKE_DB_SSLMODE", value = "verify-full" },
      { name = "LAKE_TABLE_BUCKET_ARN", value = aws_s3tables_table_bucket.lake["enabled"].arn },
    ], local.lake_audit_environment)
    secrets = [
      { name = "LAKE_DB_USER", valueFrom = "${aws_secretsmanager_secret.lake["reader"].arn}:username::" },
      { name = "LAKE_DB_PASSWORD", valueFrom = "${aws_secretsmanager_secret.lake["reader"].arn}:password::" },
      { name = "LAKE_TOKEN_KEY", valueFrom = "${aws_secretsmanager_secret.lake["token-key"].arn}:key::" },
    ]
    logConfiguration = {
      logDriver = "awslogs", options = {
        awslogs-group = aws_cloudwatch_log_group.lake["enabled"].name, awslogs-region = var.aws_region, awslogs-stream-prefix = "export"
      }
    }
  }])
}

resource "aws_iam_role" "lake_schedule" {
  for_each = local.lake
  name     = "${local.name}-lake-schedule"
  assume_role_policy = jsonencode({
    Version = "2012-10-17", Statement = [{
      Effect    = "Allow", Principal = { Service = "scheduler.amazonaws.com" }, Action = "sts:AssumeRole"
      Condition = { StringEquals = { "aws:SourceAccount" = data.aws_caller_identity.current.account_id } }
    }]
  })
}

resource "aws_iam_role_policy" "lake_schedule" {
  for_each = local.lake
  role     = aws_iam_role.lake_schedule["enabled"].id
  policy = jsonencode({
    Version = "2012-10-17", Statement = [
      {
        Effect = "Allow", Action = ["ecs:RunTask"]
        Resource = ["${aws_ecs_task_definition.lake_export["enabled"].arn_without_revision}:*",
        "${aws_ecs_task_definition.lake_judge["enabled"].arn_without_revision}:*"]
        Condition = { ArnEquals = { "ecs:cluster" = aws_ecs_cluster.main.arn } }
      },
      {
        Effect   = "Allow", Action = ["iam:PassRole"]
        Resource = [aws_iam_role.execution.arn, aws_iam_role.lake_export["enabled"].arn, aws_iam_role.lake_judge["enabled"].arn]
      },
    ]
  })
}

# Off while dev is paused (no NAT, so a run could not reach AWS) and until a start or deploy has
# finished, when the setup task has made the login the export uses.
resource "aws_scheduler_schedule" "lake_export" {
  for_each            = local.lake
  name                = "${local.name}-lake-export"
  schedule_expression = "rate(15 minutes)"
  state               = var.start_services && !var.paused ? "ENABLED" : "DISABLED"
  flexible_time_window {
    mode = "OFF"
  }

  target {
    arn      = aws_ecs_cluster.main.arn
    role_arn = aws_iam_role.lake_schedule["enabled"].arn
    ecs_parameters {
      task_definition_arn = aws_ecs_task_definition.lake_export["enabled"].arn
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
      maximum_event_age_in_seconds = local.schedule_max_event_age["lake-export"]
    }

    dead_letter_config {
      arn = aws_sqs_queue.schedule_dead_letter.arn
    }

  }

}

# The lake agent: the "Ask the lake" page's backend (python -m lake_exporter serve), behind the same
# CloudFront and internal ALB as the services at /api/v1/lake. Two tasks while dev is started, so a deploy
# or a stopped task leaves one answering; what they keep between questions is shared in the table below.

# Cached answers and questions still being worked out (both expire), and question counts, feedback and
# saved tests (which stay). Partition key: the kind of record; sort key: its key within the kind.
resource "aws_dynamodb_table" "lake_agent" {
  for_each     = local.lake
  name         = "${local.name}-lake-agent"
  billing_mode = "PAY_PER_REQUEST"
  hash_key     = "pk"
  range_key    = "sk"
  attribute {
    name = "pk"
    type = "S"
  }

  attribute {
    name = "sk"
    type = "S"
  }

  ttl {
    attribute_name = "expires"
    enabled        = true
  }

  server_side_encryption {
    enabled     = true
    kms_key_arn = aws_kms_key.main.arn
  }

  point_in_time_recovery {
    enabled = true
  }

}

resource "aws_lb_target_group" "lake_agent" {
  for_each             = local.lake
  name_prefix          = "lake-"
  port                 = 8080
  protocol             = "HTTP"
  target_type          = "ip"
  vpc_id               = module.network.vpc_id
  deregistration_delay = 30
  health_check {
    path    = "/api/v1/lake/health"
    matcher = "200"
  }
}

# HTTPS to the agent on 8443, with the certificate it makes at start (TLS_PORT). Weighted like the CRM
# services' rules (internal-alb), so both groups stay associated and alb_target_protocol picks one.
resource "aws_lb_target_group" "lake_agent_tls" {
  for_each             = local.lake
  name_prefix          = "laket-"
  port                 = 8443
  protocol             = "HTTPS"
  target_type          = "ip"
  vpc_id               = module.network.vpc_id
  deregistration_delay = 30
  health_check {
    protocol = "HTTPS"
    path     = "/api/v1/lake/health"
    matcher  = "200"
  }
}

resource "aws_lb_listener_rule" "lake_agent" {
  for_each     = local.lake
  listener_arn = module.internal_alb.listener_arn
  priority     = 45
  action {
    type = "forward"
    forward {
      target_group {
        arn    = aws_lb_target_group.lake_agent["enabled"].arn
        weight = module.internal_alb.target_weights.http
      }
      target_group {
        arn    = aws_lb_target_group.lake_agent_tls["enabled"].arn
        weight = module.internal_alb.target_weights.https
      }
    }
  }
  condition {
    path_pattern {
      values = ["/api/v1/lake", "/api/v1/lake/*"]
    }
  }
}

# Reads the lake, asks Bedrock, keeps its own table and sends its audit events; nothing else.
resource "aws_iam_role" "lake_agent" {
  for_each           = local.lake
  name               = "${local.name}-lake-agent"
  assume_role_policy = data.aws_iam_policy_document.tasks.json
}

resource "aws_iam_role_policy" "lake_agent" {
  for_each = local.lake
  role     = aws_iam_role.lake_agent["enabled"].id
  policy = jsonencode({
    Version = "2012-10-17", Statement = [
      {
        Effect = "Allow"
        Action = ["s3tables:GetTableBucket", "s3tables:ListNamespaces", "s3tables:GetNamespace", "s3tables:ListTables", "s3tables:GetTable",
        "s3tables:GetTableMetadataLocation", "s3tables:GetTableData"]
        Resource = [aws_s3tables_table_bucket.lake["enabled"].arn, "${aws_s3tables_table_bucket.lake["enabled"].arn}/table/*"]
      },
      {
        # Regional and global inference profiles, and the models they route to in any region.
        Effect = "Allow", Action = ["bedrock:InvokeModel"]
        Resource = ["arn:aws:bedrock:*::foundation-model/*", "arn:aws:bedrock:::foundation-model/*",
        "arn:aws:bedrock:*:${data.aws_caller_identity.current.account_id}:inference-profile/*"]
      },
      {
        Effect   = "Allow", Action = ["dynamodb:GetItem", "dynamodb:PutItem", "dynamodb:UpdateItem", "dynamodb:DeleteItem", "dynamodb:Query"]
        Resource = [aws_dynamodb_table.lake_agent["enabled"].arn]
      },
      {
        Effect = "Allow", Action = ["kms:Decrypt", "kms:GenerateDataKey"], Resource = [aws_kms_key.main.arn]
      },
      local.lake_audit_statement, # questions, feedback, saved tests and triage
    ]
  })
}

resource "aws_ecs_task_definition" "lake_agent" {
  for_each                 = local.lake
  family                   = "${local.name}-lake-agent"
  cpu                      = 512
  memory                   = 2048
  network_mode             = "awsvpc"
  requires_compatibilities = ["FARGATE"]
  execution_role_arn       = aws_iam_role.execution.arn
  task_role_arn            = aws_iam_role.lake_agent["enabled"].arn
  container_definitions = jsonencode([{
    name         = "lake-agent"
    image        = "${data.aws_ecr_repository.lake["enabled"].repository_url}:${lookup(var.service_image_tags, "lake-exporter", "unpublished")}"
    essential    = true
    command      = ["serve"]
    portMappings = [{ containerPort = 8080, protocol = "tcp" }, { containerPort = 8443, protocol = "tcp" }]
    environment = concat([
      { name = "PORT", value = "8080" },
      { name = "TLS_PORT", value = "8443" },
      { name = "AWS_REGION", value = var.aws_region },
      { name = "LAKE_TABLE_BUCKET_ARN", value = aws_s3tables_table_bucket.lake["enabled"].arn },
      { name = "LAKE_STATE_TABLE", value = aws_dynamodb_table.lake_agent["enabled"].name },
      { name = "USER_MANAGEMENT_URL", value = "http://user-management.crm.local:8080" },
      { name = "COGNITO_ISSUER_URI", value = local.issuer },
      { name = "COGNITO_CLIENT_IDS", value = module.cognito.human_client.id },
      { name = "COGNITO_TOKEN_URI", value = local.token_endpoint },
      { name = "LAKE_MACHINE_CLIENT_ID", value = module.cognito.machine_client_ids["lake-agent"] },
    ], local.lake_audit_environment)
    secrets = [
      { name = "LAKE_MACHINE_CLIENT_SECRET", valueFrom = "${aws_secretsmanager_secret_version.machine["lake-machine"].arn}:client_secret::" },
    ]
    logConfiguration = {
      logDriver = "awslogs", options = {
        awslogs-group = aws_cloudwatch_log_group.lake["enabled"].name, awslogs-region = var.aws_region, awslogs-stream-prefix = "agent"
      }
    }
  }])
}

resource "aws_ecs_service" "lake_agent" {
  for_each                          = local.lake
  name                              = "lake-agent"
  cluster                           = aws_ecs_cluster.main.id
  task_definition                   = aws_ecs_task_definition.lake_agent["enabled"].arn
  desired_count                     = var.start_services && !var.paused ? 2 : 0
  launch_type                       = "FARGATE"
  platform_version                  = "1.4.0"
  health_check_grace_period_seconds = 120
  deployment_circuit_breaker {
    enable   = true
    rollback = true
  }
  network_configuration {
    assign_public_ip = false
    subnets          = module.network.application_subnet_ids
    security_groups  = [aws_security_group.application.id]
  }
  # Terraform owns this task definition, so its 8443 mapping and the HTTPS group arrive in one update.
  dynamic "load_balancer" {
    for_each = concat([{ arn = aws_lb_target_group.lake_agent["enabled"].arn, port = 8080 }],
    var.alb_target_protocol == "http" ? [] : [{ arn = aws_lb_target_group.lake_agent_tls["enabled"].arn, port = 8443 }])
    content {
      target_group_arn = load_balancer.value.arn
      container_name   = "lake-agent"
      container_port   = load_balancer.value.port
    }
  }
  depends_on = [aws_lb_listener_rule.lake_agent, aws_iam_role_policy.lake_agent]
}

# Like the CRM services: 2 to 4 tasks on CPU, memory and requests per task. Terraform keeps the service's
# desired count at 2 (0 when stopped), so an apply during a scale-out resets it until scaling acts again.
# Scaling in stops a task with its in-memory ask jobs (server.py); those Admins ask again.
locals {
  lake_agent_running = var.start_services && !var.paused
  lake_agent_scaling = {
    cpu      = { metric = "ECSServiceAverageCPUUtilization", target = 60, label = null }
    memory   = { metric = "ECSServiceAverageMemoryUtilization", target = 70, label = null }
    requests = { metric = "ALBRequestCountPerTarget", target = 300, label = "requests" }
  }
}

resource "aws_appautoscaling_target" "lake_agent" {
  for_each           = local.lake
  min_capacity       = local.lake_agent_running ? 2 : 0
  max_capacity       = local.lake_agent_running ? 4 : 0
  resource_id        = "service/${aws_ecs_cluster.main.name}/${aws_ecs_service.lake_agent["enabled"].name}"
  scalable_dimension = "ecs:service:DesiredCount"
  service_namespace  = "ecs"
}

resource "aws_appautoscaling_policy" "lake_agent" {
  for_each           = var.enable_lake ? local.lake_agent_scaling : {}
  name               = "${local.name}-lake-agent-${each.key}"
  policy_type        = "TargetTrackingScaling"
  resource_id        = aws_appautoscaling_target.lake_agent["enabled"].resource_id
  scalable_dimension = aws_appautoscaling_target.lake_agent["enabled"].scalable_dimension
  service_namespace  = aws_appautoscaling_target.lake_agent["enabled"].service_namespace
  target_tracking_scaling_policy_configuration {
    target_value       = each.value.target
    scale_in_cooldown  = 300
    scale_out_cooldown = 60
    predefined_metric_specification {
      predefined_metric_type = each.value.metric
      # The target group the listener sends the agent's traffic to.
      resource_label = each.value.label == null ? null : "${module.internal_alb.arn_suffix}/${var.alb_target_protocol == "https" ? aws_lb_target_group.lake_agent_tls["enabled"].arn_suffix : aws_lb_target_group.lake_agent["enabled"].arn_suffix}"
    }
  }
}

# The online judge (python -m lake_exporter judge-online): each night it reviews a sample of the answers
# Admins were given, with a Bedrock model, and keeps its verdicts in the agent's table for the reviews page.
resource "aws_iam_role" "lake_judge" {
  for_each           = local.lake
  name               = "${local.name}-lake-judge"
  assume_role_policy = data.aws_iam_policy_document.tasks.json
}

# Asks Bedrock and reads and writes the agent's table; not the lake itself.
resource "aws_iam_role_policy" "lake_judge" {
  for_each = local.lake
  role     = aws_iam_role.lake_judge["enabled"].id
  policy = jsonencode({
    Version = "2012-10-17", Statement = [
      {
        Effect = "Allow", Action = ["bedrock:InvokeModel"]
        Resource = ["arn:aws:bedrock:*::foundation-model/*", "arn:aws:bedrock:::foundation-model/*",
        "arn:aws:bedrock:*:${data.aws_caller_identity.current.account_id}:inference-profile/*"]
      },
      {
        Effect   = "Allow", Action = ["dynamodb:GetItem", "dynamodb:PutItem", "dynamodb:Query"]
        Resource = [aws_dynamodb_table.lake_agent["enabled"].arn]
      },
      {
        Effect = "Allow", Action = ["kms:Decrypt", "kms:GenerateDataKey"], Resource = [aws_kms_key.main.arn]
      },
    ]
  })
}

resource "aws_ecs_task_definition" "lake_judge" {
  for_each                 = local.lake
  family                   = "${local.name}-lake-judge"
  cpu                      = 256
  memory                   = 512
  network_mode             = "awsvpc"
  requires_compatibilities = ["FARGATE"]
  execution_role_arn       = aws_iam_role.execution.arn
  task_role_arn            = aws_iam_role.lake_judge["enabled"].arn
  container_definitions = jsonencode([{
    name      = "lake-judge"
    image     = "${data.aws_ecr_repository.lake["enabled"].repository_url}:${lookup(var.service_image_tags, "lake-exporter", "unpublished")}"
    essential = true
    command   = ["judge-online"]
    environment = [
      { name = "AWS_REGION", value = var.aws_region },
      { name = "LAKE_STATE_TABLE", value = aws_dynamodb_table.lake_agent["enabled"].name },
    ]
    logConfiguration = {
      logDriver = "awslogs", options = {
        awslogs-group = aws_cloudwatch_log_group.lake["enabled"].name, awslogs-region = var.aws_region, awslogs-stream-prefix = "judge"
      }
    }
  }])
}

# 2am Singapore time, after a day of questions. Off while dev is paused or stopped, as the export is:
# a night that dev was off is caught up by the next run, or by running the task by hand.
resource "aws_scheduler_schedule" "lake_judge" {
  for_each                     = local.lake
  name                         = "${local.name}-lake-judge"
  schedule_expression          = "cron(0 2 * * ? *)"
  schedule_expression_timezone = "Asia/Singapore"
  state                        = var.start_services && !var.paused ? "ENABLED" : "DISABLED"
  flexible_time_window {
    mode = "OFF"
  }

  target {
    arn      = aws_ecs_cluster.main.arn
    role_arn = aws_iam_role.lake_schedule["enabled"].arn
    ecs_parameters {
      task_definition_arn = aws_ecs_task_definition.lake_judge["enabled"].arn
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
      maximum_event_age_in_seconds = local.schedule_max_event_age["lake-judge"]
    }

    dead_letter_config {
      arn = aws_sqs_queue.schedule_dead_letter.arn
    }

  }

}
