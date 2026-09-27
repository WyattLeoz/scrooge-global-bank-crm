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

variable "alb_subnet_ids" {
  description = "Private subnets for Account's internal load balancer"
  type        = list(string)
}

variable "certificate_arn" {
  description = "ACM certificate covering service_dns_name"
  type        = string
}

variable "allowed_caller_security_group_ids" {
  description = "Security groups allowed to call Account (Client Management, the public edge)"
  type        = list(string)
}

variable "private_zone_id" {
  description = "Private Route 53 zone that publishes service_dns_name"
  type        = string
}

variable "service_dns_name" {
  description = "Private DNS name other services use for Account, e.g. account.sg.crm.internal"
  type        = string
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

module "service" {
  source = "../../../infra/terraform/modules/crm-ecs-service"

  name                    = "account-management"
  container_name          = "account"
  legal_entity            = var.legal_entity
  region                  = var.region
  ecs_cluster_name        = var.ecs_cluster_name
  vpc_id                  = var.vpc_id
  subnet_ids              = var.private_subnet_ids
  app_security_group_id   = var.app_security_group_id
  task_execution_role_arn = var.task_execution_role_arn
  task_role_arn           = var.task_role_arn
  image                   = var.image

  environment = {
    COGNITO_ISSUER                     = var.cognito_issuer
    COGNITO_CLIENT_ID                  = var.cognito_client_id
    COGNITO_TOKEN_URI                  = var.cognito_token_uri
    USER_MANAGEMENT_CLIENT_ID          = var.user_management_client_id
    CLIENT_MANAGEMENT_CLIENT_ID        = var.client_management_client_id
    CLIENT_MANAGEMENT_CALLER_CLIENT_ID = var.client_management_caller_client_id
    CRM_LEGAL_ENTITY_ID                = var.legal_entity
    USER_SERVICE_URL                   = var.user_service_url
    CLIENT_SERVICE_URL                 = var.client_service_url
    TRANSACTION_SERVICE_URL            = var.transaction_service_url
    DATABASE_USERNAME                  = "account_admin"
  }

  secrets = {
    DATABASE_URL                    = "/${var.legal_entity}/account/database-url"
    DATABASE_PASSWORD               = "${aws_rds_cluster.account.master_user_secret[0].secret_arn}:password::"
    USER_MANAGEMENT_CLIENT_SECRET   = var.user_management_client_secret_arn
    CLIENT_MANAGEMENT_CLIENT_SECRET = var.client_management_client_secret_arn
  }

  load_balancer = {
    subnet_ids                        = var.alb_subnet_ids
    certificate_arn                   = var.certificate_arn
    allowed_caller_security_group_ids = var.allowed_caller_security_group_ids
    private_zone_id                   = var.private_zone_id
    dns_name                          = var.service_dns_name
  }
}

output "service_url" {
  description = "Base URL for Client Management's CRM_ACCOUNT_MANAGEMENT_BASE_URL"
  value       = module.service.service_url
}

# Resources moved into the shared module when it was extracted; keeps addresses stable.
moved {
  from = aws_cloudwatch_log_group.account
  to   = module.service.aws_cloudwatch_log_group.this
}

moved {
  from = aws_ecs_task_definition.account
  to   = module.service.aws_ecs_task_definition.this
}

moved {
  from = aws_ecs_service.account
  to   = module.service.aws_ecs_service.this
}

moved {
  from = aws_appautoscaling_target.account
  to   = module.service.aws_appautoscaling_target.this[0]
}

moved {
  from = aws_appautoscaling_policy.cpu
  to   = module.service.aws_appautoscaling_policy.cpu[0]
}
