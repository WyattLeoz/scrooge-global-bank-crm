# The synthetic core-banking transaction source (services/client-management/simulator), off unless
# enable_transaction_simulator. It is the "external bank": the scheduled import task
# (transaction-import.tf) reaches it over private HTTP (crm.core-banking.allowed-private-http-base-url)
# and imports its new transactions. It emits transactions only for the seeded demo accounts, whose IDs
# the seed task publishes to the core-banking-roster secret. It has no public route and no database
# access.

locals {
  simulator         = var.enable_transaction_simulator ? { enabled = true } : {}
  simulator_url     = "http://core-banking-simulator.crm.local:8080"
  core_banking_url  = var.enable_transaction_simulator ? local.simulator_url : var.core_banking_base_url
  simulator_secrets = var.enable_transaction_simulator ? [for name in ["core-banking-oauth", "core-banking-roster", "transaction-import-db"] : aws_secretsmanager_secret.runtime[name].arn] : []
}

data "aws_ecr_repository" "core_banking_simulator" {
  for_each = local.simulator
  name     = "${var.project_name}/core-banking-simulator"
}

resource "aws_cloudwatch_log_group" "simulator" {
  for_each          = local.simulator
  name              = "/ecs/${local.name}/core-banking-simulator"
  retention_in_days = 30
  kms_key_id        = aws_kms_key.main.arn
}

resource "aws_iam_role" "simulator" {
  for_each           = local.simulator
  name               = "${local.name}-core-banking-simulator"
  assume_role_policy = data.aws_iam_policy_document.tasks.json
}

resource "aws_iam_role_policy" "simulator" {
  for_each = local.simulator
  role     = aws_iam_role.simulator["enabled"].id
  policy = jsonencode({
    Version = "2012-10-17", Statement = [
      {
        Effect = "Allow", Action = ["secretsmanager:GetSecretValue"], Resource = [aws_secretsmanager_secret.runtime["core-banking-roster"].arn]
      },
      {
        Effect = "Allow", Action = ["kms:Decrypt"], Resource = [aws_kms_key.main.arn]
      }
    ]
  })
}

resource "aws_service_discovery_service" "simulator" {
  for_each = local.simulator
  name     = "core-banking-simulator"
  dns_config {
    namespace_id = aws_service_discovery_private_dns_namespace.main.id
    dns_records {
      type = "A"
      ttl  = 10
    }
    routing_policy = "MULTIVALUE"
  }
}

resource "aws_ecs_task_definition" "simulator" {
  for_each                 = local.simulator
  family                   = "${local.name}-core-banking-simulator"
  cpu                      = 256
  memory                   = 512
  network_mode             = "awsvpc"
  requires_compatibilities = ["FARGATE"]
  execution_role_arn       = aws_iam_role.execution.arn
  task_role_arn            = aws_iam_role.simulator["enabled"].arn
  container_definitions = jsonencode([{
    name         = "core-banking-simulator"
    image        = "${data.aws_ecr_repository.core_banking_simulator["enabled"].repository_url}:${local.simulator_image_tag}"
    essential    = true
    portMappings = [{ containerPort = 8080, protocol = "tcp" }]
    environment = [
      { name = "DEMO_CORE_BANKING_MODE", value = "live" },
      { name = "DEMO_CORE_BANKING_HOST", value = "0.0.0.0" },
      { name = "DEMO_CORE_BANKING_PORT", value = "8080" },
      { name = "DEMO_ROSTER_SECRET_ID", value = aws_secretsmanager_secret.runtime["core-banking-roster"].arn },
      { name = "AWS_REGION", value = var.aws_region },
      { name = "AWS_DEFAULT_REGION", value = var.aws_region },
    ]
    secrets = [
      { name = "DEMO_CORE_BANKING_CLIENT_ID", valueFrom = "${aws_secretsmanager_secret.runtime["core-banking-oauth"].arn}:client_id::" },
      { name = "DEMO_CORE_BANKING_CLIENT_SECRET", valueFrom = "${aws_secretsmanager_secret.runtime["core-banking-oauth"].arn}:client_secret::" },
    ]
    logConfiguration = {
      logDriver = "awslogs", options = {
        awslogs-group = aws_cloudwatch_log_group.simulator["enabled"].name, awslogs-region = var.aws_region, awslogs-stream-prefix = "app"
      }
    }
  }])
}

# One task is enough: the feed is stateless and deterministic.
resource "aws_ecs_service" "simulator" {
  for_each         = local.simulator
  name             = "core-banking-simulator"
  cluster          = aws_ecs_cluster.main.id
  task_definition  = aws_ecs_task_definition.simulator["enabled"].arn
  desired_count    = var.start_services && !var.paused ? 1 : 0
  launch_type      = "FARGATE"
  platform_version = "1.4.0"
  deployment_circuit_breaker {
    enable   = true
    rollback = true
  }
  network_configuration {
    assign_public_ip = false
    subnets          = module.network.application_subnet_ids
    security_groups  = [aws_security_group.application.id]
  }
  service_registries {
    registry_arn = aws_service_discovery_service.simulator["enabled"].arn
  }
  depends_on = [aws_iam_role_policy.simulator]
}

# The seed task writes the roster, generates the OAuth secret and gives the import task its database
# login. Without the simulator it keeps its execution role only.
resource "aws_iam_role" "seed_demo" {
  for_each           = local.simulator
  name               = "${local.name}-seed-demo"
  assume_role_policy = data.aws_iam_policy_document.tasks.json
}

resource "aws_iam_role_policy" "seed_demo" {
  for_each = local.simulator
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
