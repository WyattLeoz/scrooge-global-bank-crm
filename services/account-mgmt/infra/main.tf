terraform {
  required_version = ">= 1.8"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
  }
}

provider "aws" {
  region = var.region

  default_tags {
    tags = {
      Service     = "account-management"
      LegalEntity = var.legal_entity
    }
  }
}

variable "region" {
  type    = string
  default = "ap-southeast-1"
}

variable "legal_entity" {
  type = string
}

variable "vpc_id" {
  type = string
}

variable "private_subnet_ids" {
  type = list(string)
}

variable "alb_target_group_arn" {
  type = string
}

variable "ecs_cluster_name" {
  type = string
}

variable "image" {
  type = string
}

variable "app_security_group_id" {
  type = string
}

variable "db_security_group_id" {
  type = string
}

variable "task_execution_role_arn" {
  type = string
}

variable "task_role_arn" {
  type = string
}

variable "cognito_issuer" {
  type = string
}

variable "cognito_client_id" {
  type = string
}

variable "cognito_token_uri" {
  type = string
}

variable "user_management_client_id" {
  type = string
}

variable "user_management_client_secret_arn" {
  type      = string
  sensitive = true
}

variable "client_management_client_id" {
  type = string
}

variable "client_management_client_secret_arn" {
  type      = string
  sensitive = true
}

variable "client_management_caller_client_id" {
  description = "OAuth client_id used by Client Management when calling Account internal APIs"
  type        = string
}

variable "user_service_url" {
  type = string
}

variable "client_service_url" {
  type = string
}

variable "transaction_service_url" {
  type = string
}

variable "audit_service_url" {
  type = string
}

resource "aws_rds_cluster" "account" {
  cluster_identifier          = "${var.legal_entity}-account"
  engine                      = "aurora-postgresql"
  engine_mode                 = "provisioned"
  database_name               = "account_management"
  master_username             = "account_admin"
  manage_master_user_password = true
  storage_encrypted           = true
  db_subnet_group_name        = aws_db_subnet_group.account.name
  vpc_security_group_ids      = [var.db_security_group_id]
  backup_retention_period     = 30
  preferred_backup_window     = "18:00-19:00"
  deletion_protection         = true
  copy_tags_to_snapshot       = true

  serverlessv2_scaling_configuration {
    min_capacity = 0.5
    max_capacity = 8
  }
}

resource "aws_db_subnet_group" "account" {
  name       = "${var.legal_entity}-account"
  subnet_ids = var.private_subnet_ids
}

resource "aws_rds_cluster_instance" "account" {
  count               = 2
  identifier          = "${var.legal_entity}-account-${count.index}"
  cluster_identifier  = aws_rds_cluster.account.id
  instance_class      = "db.serverless"
  engine              = aws_rds_cluster.account.engine
  availability_zone   = null
  publicly_accessible = false
}

resource "aws_cloudwatch_log_group" "account" {
  name              = "/ecs/${var.legal_entity}/account-management"
  retention_in_days = 30
}

resource "aws_ecs_task_definition" "account" {
  family                   = "${var.legal_entity}-account-management"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = 512
  memory                   = 1024
  execution_role_arn       = var.task_execution_role_arn
  task_role_arn            = var.task_role_arn
  container_definitions = jsonencode([
    {
      name      = "account"
      image     = var.image
      essential = true
      portMappings = [
        {
          containerPort = 8080
          protocol      = "tcp"
        }
      ]
      environment = [
        {
          name  = "COGNITO_ISSUER"
          value = var.cognito_issuer
        },
        {
          name  = "COGNITO_CLIENT_ID"
          value = var.cognito_client_id
        },
        {
          name  = "COGNITO_TOKEN_URI"
          value = var.cognito_token_uri
        },
        {
          name  = "USER_MANAGEMENT_CLIENT_ID"
          value = var.user_management_client_id
        },
        {
          name  = "CLIENT_MANAGEMENT_CLIENT_ID"
          value = var.client_management_client_id
        },
        {
          name  = "CLIENT_MANAGEMENT_CALLER_CLIENT_ID"
          value = var.client_management_caller_client_id
        },
        {
          name  = "CRM_LEGAL_ENTITY_ID"
          value = var.legal_entity
        },
        {
          name  = "USER_SERVICE_URL"
          value = var.user_service_url
        },
        {
          name  = "CLIENT_SERVICE_URL"
          value = var.client_service_url
        },
        {
          name  = "TRANSACTION_SERVICE_URL"
          value = var.transaction_service_url
        },
        {
          name  = "AUDIT_SERVICE_URL"
          value = var.audit_service_url
        },
        {
          name  = "DATABASE_USERNAME"
          value = "account_admin"
        }
      ]
      secrets = [
        {
          name      = "DATABASE_URL"
          valueFrom = "/${var.legal_entity}/account/database-url"
        },
        {
          name      = "DATABASE_PASSWORD"
          valueFrom = "${aws_rds_cluster.account.master_user_secret[0].secret_arn}:password::"
        },
        {
          name      = "USER_MANAGEMENT_CLIENT_SECRET"
          valueFrom = var.user_management_client_secret_arn
        },
        {
          name      = "CLIENT_MANAGEMENT_CLIENT_SECRET"
          valueFrom = var.client_management_client_secret_arn
        }
      ]
      logConfiguration = {
        logDriver = "awslogs"
        options = {
          "awslogs-group"         = aws_cloudwatch_log_group.account.name
          "awslogs-region"        = var.region
          "awslogs-stream-prefix" = "account"
        }
      }
      healthCheck = {
        command     = ["CMD-SHELL", "wget -qO- http://localhost:8080/actuator/health/readiness || exit 1"]
        interval    = 30
        timeout     = 5
        retries     = 3
        startPeriod = 60
      }
    }
  ])
}

resource "aws_ecs_service" "account" {
  name                               = "account-management"
  cluster                            = var.ecs_cluster_name
  task_definition                    = aws_ecs_task_definition.account.arn
  desired_count                      = 2
  launch_type                        = "FARGATE"
  deployment_minimum_healthy_percent = 100
  deployment_maximum_percent         = 200
  enable_execute_command             = false
  health_check_grace_period_seconds  = 60

  network_configuration {
    subnets          = var.private_subnet_ids
    security_groups  = [var.app_security_group_id]
    assign_public_ip = false
  }

  load_balancer {
    target_group_arn = var.alb_target_group_arn
    container_name   = "account"
    container_port   = 8080
  }
}

resource "aws_appautoscaling_target" "account" {
  max_capacity       = 10
  min_capacity       = 2
  resource_id        = "service/${var.ecs_cluster_name}/${aws_ecs_service.account.name}"
  scalable_dimension = "ecs:service:DesiredCount"
  service_namespace  = "ecs"
}

resource "aws_appautoscaling_policy" "cpu" {
  name               = "cpu-60"
  policy_type        = "TargetTrackingScaling"
  resource_id        = aws_appautoscaling_target.account.resource_id
  scalable_dimension = aws_appautoscaling_target.account.scalable_dimension
  service_namespace  = aws_appautoscaling_target.account.service_namespace

  target_tracking_scaling_policy_configuration {
    target_value = 60

    predefined_metric_specification {
      predefined_metric_type = "ECSServiceAverageCPUUtilization"
    }

    scale_in_cooldown  = 120
    scale_out_cooldown = 30
  }
}
