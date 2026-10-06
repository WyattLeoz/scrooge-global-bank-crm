module "network" {
  source = "../../modules/network"

  availability_zones = var.availability_zones
  name_prefix        = local.name_prefix
  tags               = local.common_tags
}

data "aws_caller_identity" "current" {}

resource "aws_security_group" "ecs" {
  name        = "${local.name_prefix}-ecs"
  description = "Outbound access for private ECS tasks"
  vpc_id      = module.network.vpc_id

  egress {
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"]
  }
}

resource "aws_security_group" "database" {
  name        = "${local.name_prefix}-database"
  description = "PostgreSQL access from ECS tasks"
  vpc_id      = module.network.vpc_id

  ingress {
    from_port       = 5432
    to_port         = 5432
    protocol        = "tcp"
    security_groups = [aws_security_group.ecs.id]
  }
}

resource "aws_db_subnet_group" "main" {
  name       = local.name_prefix
  subnet_ids = module.network.data_subnet_ids
}

resource "aws_rds_cluster" "main" {
  cluster_identifier          = "${local.name_prefix}-aurora"
  engine                      = "aurora-postgresql"
  engine_mode                 = "provisioned"
  engine_version              = var.aurora_engine_version
  database_name               = "user_management"
  master_username             = "user_admin"
  manage_master_user_password = true
  storage_encrypted           = true
  db_subnet_group_name        = aws_db_subnet_group.main.name
  vpc_security_group_ids      = [aws_security_group.database.id]
  backup_retention_period     = 1
  deletion_protection         = false
  copy_tags_to_snapshot       = true
  skip_final_snapshot         = true

  serverlessv2_scaling_configuration {
    min_capacity = var.aurora_min_capacity
    max_capacity = var.aurora_max_capacity
  }

  lifecycle {
    precondition {
      condition     = var.aurora_max_capacity >= var.aurora_min_capacity
      error_message = "Aurora maximum capacity must not be below its minimum capacity."
    }
  }
}

resource "aws_rds_cluster_instance" "writer" {
  identifier          = "${local.name_prefix}-writer"
  cluster_identifier  = aws_rds_cluster.main.id
  instance_class      = "db.serverless"
  engine              = aws_rds_cluster.main.engine
  engine_version      = aws_rds_cluster.main.engine_version
  publicly_accessible = false
}

resource "aws_cognito_user_pool" "main" {
  name                     = local.name_prefix
  auto_verified_attributes = ["email"]
  mfa_configuration        = "OPTIONAL"

  software_token_mfa_configuration {
    enabled = true
  }

  password_policy {
    minimum_length                   = 12
    require_lowercase                = true
    require_numbers                  = true
    require_symbols                  = true
    require_uppercase                = true
    temporary_password_validity_days = 7
  }

  username_attributes = ["email"]
}

resource "aws_cognito_user_pool_domain" "main" {
  domain       = "${local.name_prefix}-${data.aws_caller_identity.current.account_id}"
  user_pool_id = aws_cognito_user_pool.main.id
}

resource "aws_cognito_resource_server" "user_management" {
  identifier   = "user-management"
  name         = "User Management"
  user_pool_id = aws_cognito_user_pool.main.id

  scope {
    scope_name        = "authorization.check"
    scope_description = "Perform authorization checks"
  }
  scope {
    scope_name        = "audit-events.write"
    scope_description = "Append canonical audit events"
  }
  scope {
    scope_name        = "audit-events.read"
    scope_description = "Read safe audit activity"
  }
}

resource "aws_cognito_user_pool_client" "human" {
  name                                 = "${local.name_prefix}-human"
  user_pool_id                         = aws_cognito_user_pool.main.id
  generate_secret                      = false
  prevent_user_existence_errors        = "ENABLED"
  allowed_oauth_flows_user_pool_client = false
  explicit_auth_flows                  = ["ALLOW_REFRESH_TOKEN_AUTH", "ALLOW_USER_SRP_AUTH"]
}

resource "aws_cognito_user_pool_client" "machine" {
  for_each = {
    account-service     = ["user-management/authorization.check", "user-management/audit-events.write"]
    client-service      = ["user-management/authorization.check", "user-management/audit-events.write", "user-management/audit-events.read"]
    transaction-service = ["user-management/authorization.check"]
  }

  name                                 = "${local.name_prefix}-${each.key}"
  user_pool_id                         = aws_cognito_user_pool.main.id
  generate_secret                      = true
  prevent_user_existence_errors        = "ENABLED"
  allowed_oauth_flows_user_pool_client = true
  allowed_oauth_flows                  = ["client_credentials"]
  allowed_oauth_scopes                 = each.value
  supported_identity_providers         = ["COGNITO"]

  depends_on = [aws_cognito_resource_server.user_management]
}

resource "aws_ecr_repository" "user_management" {
  name                 = "${local.name_prefix}/user-management"
  image_tag_mutability = "IMMUTABLE"
  force_delete         = true

  encryption_configuration { encryption_type = "AES256" }
  image_scanning_configuration { scan_on_push = true }
}

resource "aws_ecr_lifecycle_policy" "user_management" {
  repository = aws_ecr_repository.user_management.name
  policy = jsonencode({
    rules = [{
      rulePriority = 1
      description  = "Keep the 20 newest images"
      selection = {
        tagStatus   = "any"
        countType   = "imageCountMoreThan"
        countNumber = 20
      }
      action = { type = "expire" }
    }]
  })
}

resource "aws_cloudwatch_log_group" "user_management" {
  name              = "/ecs/${local.name_prefix}/user-management"
  retention_in_days = 30
}

resource "aws_dynamodb_table" "audit" {
  name         = "${local.name_prefix}-audit"
  billing_mode = "PAY_PER_REQUEST"
  hash_key     = "event_id"

  attribute {
    name = "event_id"
    type = "S"
  }
  attribute {
    name = "audit_list_partition"
    type = "S"
  }
  attribute {
    name = "audit_list_sort"
    type = "S"
  }
  attribute {
    name = "source_resource_partition"
    type = "S"
  }
  attribute {
    name = "source_resource_sort"
    type = "S"
  }

  global_secondary_index {
    name            = "audit-list-by-occurred-at"
    projection_type = "ALL"

    key_schema {
      attribute_name = "audit_list_partition"
      key_type       = "HASH"
    }
    key_schema {
      attribute_name = "audit_list_sort"
      key_type       = "RANGE"
    }
  }

  global_secondary_index {
    name            = "audit-by-source-resource"
    projection_type = "ALL"

    key_schema {
      attribute_name = "source_resource_partition"
      key_type       = "HASH"
    }
    key_schema {
      attribute_name = "source_resource_sort"
      key_type       = "RANGE"
    }
  }

  point_in_time_recovery { enabled = true }
  server_side_encryption { enabled = true }
}

resource "random_password" "verification" {
  length  = 48
  special = false
}

resource "aws_secretsmanager_secret" "verification" {
  name                    = "${local.name_prefix}/user-management/verification"
  recovery_window_in_days = 0
}

resource "aws_secretsmanager_secret_version" "verification" {
  secret_id     = aws_secretsmanager_secret.verification.id
  secret_string = random_password.verification.result
}

resource "aws_ecs_cluster" "main" {
  name = local.name_prefix

  setting {
    name  = "containerInsights"
    value = "enabled"
  }
}

data "aws_iam_policy_document" "ecs_assume_role" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["ecs-tasks.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "execution" {
  name               = "${local.name_prefix}-ecs-execution"
  assume_role_policy = data.aws_iam_policy_document.ecs_assume_role.json
}

resource "aws_iam_role_policy_attachment" "execution" {
  role       = aws_iam_role.execution.name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AmazonECSTaskExecutionRolePolicy"
}

data "aws_iam_policy_document" "execution_secrets" {
  statement {
    actions   = ["secretsmanager:GetSecretValue"]
    resources = [aws_rds_cluster.main.master_user_secret[0].secret_arn]
  }
}

resource "aws_iam_role_policy" "execution_secrets" {
  name   = "read-task-secrets"
  role   = aws_iam_role.execution.id
  policy = data.aws_iam_policy_document.execution_secrets.json
}

resource "aws_iam_role" "user_management" {
  name               = "${local.name_prefix}-user-management"
  assume_role_policy = data.aws_iam_policy_document.ecs_assume_role.json
}

data "aws_iam_policy_document" "user_management" {
  statement {
    actions   = ["dynamodb:GetItem", "dynamodb:PutItem", "dynamodb:Query"]
    resources = [aws_dynamodb_table.audit.arn, "${aws_dynamodb_table.audit.arn}/index/*"]
  }
  statement {
    actions   = ["cognito-idp:AdminCreateUser", "cognito-idp:AdminDeleteUser", "cognito-idp:AdminDisableUser", "cognito-idp:AdminEnableUser", "cognito-idp:AdminGetUser", "cognito-idp:AdminSetUserPassword", "cognito-idp:AdminUpdateUserAttributes"]
    resources = [aws_cognito_user_pool.main.arn]
  }
  statement {
    actions   = ["secretsmanager:GetSecretValue"]
    resources = [aws_secretsmanager_secret.verification.arn]
  }
}

resource "aws_iam_role_policy" "user_management" {
  name   = "user-management-runtime"
  role   = aws_iam_role.user_management.id
  policy = data.aws_iam_policy_document.user_management.json
}

resource "aws_ecs_task_definition" "user_management" {
  family                   = "${local.name_prefix}-user-management"
  cpu                      = 512
  memory                   = 1024
  network_mode             = "awsvpc"
  requires_compatibilities = ["FARGATE"]
  execution_role_arn       = aws_iam_role.execution.arn
  task_role_arn            = aws_iam_role.user_management.arn

  container_definitions = jsonencode([{
    name         = "user-management"
    image        = "${aws_ecr_repository.user_management.repository_url}:${var.user_management_image_tag}"
    essential    = true
    portMappings = [{ containerPort = 8080, hostPort = 8080, protocol = "tcp" }]
    environment = [
      { name = "AWS_REGION", value = var.aws_region },
      { name = "AUDIT_TABLE_NAME", value = aws_dynamodb_table.audit.name },
      { name = "COGNITO_ISSUER_URI", value = "https://cognito-idp.${var.aws_region}.amazonaws.com/${aws_cognito_user_pool.main.id}" },
      { name = "COGNITO_USER_POOL_ID", value = aws_cognito_user_pool.main.id },
      { name = "COGNITO_HUMAN_CLIENT_ID", value = aws_cognito_user_pool_client.human.id },
      { name = "COGNITO_ACCOUNT_SERVICE_CLIENT_ID", value = aws_cognito_user_pool_client.machine["account-service"].id },
      { name = "COGNITO_CLIENT_SERVICE_CLIENT_ID", value = aws_cognito_user_pool_client.machine["client-service"].id },
      { name = "COGNITO_TRANSACTION_SERVICE_CLIENT_ID", value = aws_cognito_user_pool_client.machine["transaction-service"].id },
      { name = "DB_URL", value = "jdbc:postgresql://${aws_rds_cluster.main.endpoint}:5432/user_management?sslmode=require" },
      { name = "LEGAL_ENTITY_ID", value = "dev" },
      { name = "NOTIFICATION_SENDER_ADDRESS", value = "noreply@example.invalid" },
      { name = "VERIFICATION_SECRET_ID", value = aws_secretsmanager_secret.verification.id }
    ]
    secrets = [
      { name = "DB_USERNAME", valueFrom = "${aws_rds_cluster.main.master_user_secret[0].secret_arn}:username::" },
      { name = "DB_PASSWORD", valueFrom = "${aws_rds_cluster.main.master_user_secret[0].secret_arn}:password::" }
    ]
    logConfiguration = {
      logDriver = "awslogs"
      options = {
        awslogs-group         = aws_cloudwatch_log_group.user_management.name
        awslogs-region        = var.aws_region
        awslogs-stream-prefix = "ecs"
      }
    }
  }])
}

resource "aws_ecs_service" "user_management" {
  name            = "user-management"
  cluster         = aws_ecs_cluster.main.id
  task_definition = aws_ecs_task_definition.user_management.arn
  desired_count   = var.user_management_desired_count
  launch_type     = "FARGATE"

  network_configuration {
    assign_public_ip = false
    security_groups  = [aws_security_group.ecs.id]
    subnets          = module.network.application_subnet_ids
  }

}
