resource "aws_iam_role" "provision" {
  name               = "${local.name}-database-tools"
  assume_role_policy = data.aws_iam_policy_document.tasks.json
}

resource "aws_iam_role_policy" "provision" {
  role = aws_iam_role.provision.id
  policy = jsonencode({
    Version = "2012-10-17", Statement = [
      {
        Effect = "Allow", Action = ["secretsmanager:PutSecretValue", "secretsmanager:DescribeSecret"], Resource = concat([for secret in aws_secretsmanager_secret.database : secret.arn], [for secret in aws_secretsmanager_secret.runtime : secret.arn])
      },

      {
        Effect = "Allow", Action = ["cognito-idp:DescribeUserPoolClient"], Resource = [module.cognito.user_pool_arn]
      }

    ]
    }
  )
}

resource "aws_ecs_task_definition" "provision" {
  family                   = "${local.name}-database-tools"
  cpu                      = 256
  memory                   = 512
  network_mode             = "awsvpc"
  requires_compatibilities = ["FARGATE"]
  execution_role_arn       = aws_iam_role.execution.arn
  task_role_arn            = aws_iam_role.provision.arn
  container_definitions = jsonencode([{
    name      = "database-tools"
    image     = "${data.aws_ecr_repository.database_tools.repository_url}:${var.tools_image_tag}"
    essential = true
    environment = [
      {
        name = "AWS_REGION", value = var.aws_region
      },

      {
        name = "DB_HOST", value = module.aurora.endpoint
      },

      {
        name = "DB_SSLMODE", value = "verify-full"
      },

      {
        name = "DATABASES", value = jsonencode({
          for name in local.boundaries : name => {
            database = replace(name, "-", "_"), schema = lookup(local.implemented, name, {
              schema = replace(name, "-", "_"), database = replace(name, "-", "_")
              }
            ).schema, app_secret = aws_secretsmanager_secret.database["${name}/app"].arn, migrator_secret = aws_secretsmanager_secret.database["${name}/migrator"].arn
          }
          }
        )
      },

      {
        name = "RUNTIME_SECRETS", value = jsonencode({
          for name, secret in aws_secretsmanager_secret.runtime : name => secret.arn
          }
        )
      },

      {
        name = "USER_POOL_ID", value = module.cognito.user_pool_id
      },

      {
        name = "MACHINE_CLIENTS", value = jsonencode({
          client-machine   = module.cognito.machine_client_ids["client-service"]
          outreach-machine = module.cognito.machine_client_ids["outreach-service"]
          }
        )
      }

    ]
    secrets = [for field in ["username", "password"] : {
      name = "ADMIN_${upper(field)}", valueFrom = "${module.aurora.master_secret_arn}:${field}::"
      }
    ]
    logConfiguration = {
      logDriver = "awslogs", options = {
        awslogs-group = aws_cloudwatch_log_group.task["database-tools"].name, awslogs-region = var.aws_region, awslogs-stream-prefix = "setup"
      }
    }

    }
  ])
  depends_on = [module.aurora, aws_iam_role_policy.provision]
}

resource "aws_ecs_task_definition" "migration" {
  for_each                 = local.active
  family                   = "${local.name}-${each.key}-migration"
  cpu                      = 256
  memory                   = 512
  network_mode             = "awsvpc"
  requires_compatibilities = ["FARGATE"]
  execution_role_arn       = aws_iam_role.execution.arn
  container_definitions = jsonencode([{
    name      = "migration"
    image     = "${data.aws_ecr_repository.service[each.key].repository_url}:${local.migration_image_tags[each.key]}-migration"
    essential = true
    command   = ["validate", "migrate"]
    environment = [
      {
        name = "FLYWAY_URL", value = "jdbc:postgresql://${module.aurora.endpoint}:5432/${each.value.database}?${local.jdbc_tls}"
      },

      {
        name = "FLYWAY_DEFAULT_SCHEMA", value = each.value.schema
      },

      {
        name = "FLYWAY_SCHEMAS", value = each.value.schema
      },

      {
        name = "FLYWAY_LOCATIONS", value = "filesystem:/flyway/sql"
      },

      {
        name = "FLYWAY_CLEAN_DISABLED", value = "true"
      },

      {
        name = "FLYWAY_CONNECT_RETRIES", value = "30"
      },

      {
        # validate runs before migrate, so on a fresh database every migration is
        # pending; treat pending as expected and still fail on changed or missing ones.
        name = "FLYWAY_IGNORE_MIGRATION_PATTERNS", value = "*:pending"
      }

    ]
    secrets = [
      {
        name = "FLYWAY_USER", valueFrom = "${aws_secretsmanager_secret.database["${each.key}/migrator"].arn}:username::"
      },

      {
        name = "FLYWAY_PASSWORD", valueFrom = "${aws_secretsmanager_secret.database["${each.key}/migrator"].arn}:password::"
      }

    ]
    logConfiguration = {
      logDriver = "awslogs", options = {
        awslogs-group = aws_cloudwatch_log_group.task[each.key].name, awslogs-region = var.aws_region, awslogs-stream-prefix = "migration"
      }
    }

    }
  ])
}

resource "aws_ecs_task_definition" "bootstrap_root" {
  family                   = "${local.name}-bootstrap-root"
  cpu                      = 512
  memory                   = 1024
  network_mode             = "awsvpc"
  requires_compatibilities = ["FARGATE"]
  execution_role_arn       = aws_iam_role.execution.arn
  task_role_arn            = module.service["user-management"].task_role_arn
  container_definitions = jsonencode([merge(jsondecode(module.service["user-management"].container_definitions)[0], {
    environment = concat(
      [for item in jsondecode(module.service["user-management"].container_definitions)[0].environment : item if !contains(["IDENTITY_DISPATCHER_ENABLED", "AUDIT_DISPATCHER_ENABLED", "NOTIFICATION_DISPATCHER_ENABLED"], item.name)],
      [
        { name = "SPRING_MAIN_WEB_APPLICATION_TYPE", value = "none" },
        { name = "CRM_MAINTENANCE_COMMAND", value = "bootstrap-root" },
        { name = "IDENTITY_DISPATCHER_ENABLED", value = "false" },
        { name = "AUDIT_DISPATCHER_ENABLED", value = "false" },
        { name = "NOTIFICATION_DISPATCHER_ENABLED", value = "false" },
      ]
    )
  })])
}

# Dev-only demo clients, accounts and transactions for every Agent (scripts/db/seed_demo.py).
# Same image and administrator login as setup; it needs no AWS permissions of its own.
resource "aws_ecs_task_definition" "seed_demo" {
  family                   = "${local.name}-seed-demo"
  cpu                      = 256
  memory                   = 512
  network_mode             = "awsvpc"
  requires_compatibilities = ["FARGATE"]
  execution_role_arn       = aws_iam_role.execution.arn
  task_role_arn            = var.enable_transaction_simulator ? aws_iam_role.seed_demo["enabled"].arn : null
  container_definitions = jsonencode([{
    name       = "seed-demo"
    image      = "${data.aws_ecr_repository.database_tools.repository_url}:${var.tools_image_tag}"
    essential  = true
    entryPoint = ["python", "seed_demo.py"]
    environment = concat([
      { name = "DB_HOST", value = module.aurora.endpoint },
      { name = "DB_SSLMODE", value = "verify-full" },
      { name = "LEGAL_ENTITY_ID", value = "sg" },
      ], var.enable_transaction_simulator ? [
      { name = "SIMULATOR_ROSTER_SECRET_ID", value = aws_secretsmanager_secret.runtime["core-banking-roster"].arn },
      { name = "SIMULATOR_OAUTH_SECRET_ID", value = aws_secretsmanager_secret.runtime["core-banking-oauth"].arn },
      { name = "IMPORTER_DB_SECRET_ID", value = aws_secretsmanager_secret.runtime["transaction-import-db"].arn },
      { name = "AWS_REGION", value = var.aws_region },
    ] : [])
    secrets = [for field in ["username", "password"] : {
      name = "ADMIN_${upper(field)}", valueFrom = "${module.aurora.master_secret_arn}:${field}::"
    }]
    logConfiguration = {
      logDriver = "awslogs", options = {
        awslogs-group = aws_cloudwatch_log_group.task["database-tools"].name, awslogs-region = var.aws_region, awslogs-stream-prefix = "seed-demo"
      }
    }
  }])
  depends_on = [module.aurora]
}
