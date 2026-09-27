# User Management for one legal entity: Aurora PostgreSQL, the API service behind an
# internal load balancer, and a dedicated worker service that runs the audit, identity and
# notification dispatchers away from the latency-critical authorization checks.
#
# ECS cluster, VPC, security groups and IAM roles are inputs, as for Account Management.
# The shared audit table comes from infra/shared-audit-stack.yaml (CloudFormation), read
# through its exports; see docs/shared-audit-operations.md.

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
      Service     = "user-management"
      LegalEntity = var.legal_entity
    }
  }
}

# ---------------------------------------------------------------------------
# Inputs
# ---------------------------------------------------------------------------

variable "region" {
  type    = string
  default = "ap-southeast-1"
}

variable "legal_entity" {
  description = "Must equal Client's and Account's CRM_LEGAL_ENTITY_ID in this deployment"
  type        = string
}

variable "vpc_id" {
  type = string
}

variable "private_subnet_ids" {
  type = list(string)
}

variable "alb_subnet_ids" {
  description = "Private subnets for User Management's internal load balancer"
  type        = list(string)
}

variable "certificate_arn" {
  description = "ACM certificate covering service_dns_name"
  type        = string
}

variable "allowed_caller_security_group_ids" {
  description = "Security groups allowed to call User Management (Account, Client, the public edge)"
  type        = list(string)
}

variable "private_zone_id" {
  description = "Private Route 53 zone that publishes service_dns_name"
  type        = string
}

variable "service_dns_name" {
  description = "Private DNS name other services use for User Management, e.g. users.sg.crm.internal"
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

variable "task_role_name" {
  description = "Name of the task role, so the shared audit table policy can be attached to it"
  type        = string
}

variable "shared_audit_stack_name" {
  description = "CloudFormation stack name of infra/shared-audit-stack.yaml for this legal entity"
  type        = string
}

variable "cognito_issuer_uri" {
  type = string
}

variable "cognito_user_pool_id" {
  type = string
}

variable "cognito_human_client_id" {
  description = "App client ID the frontend uses; human tokens must carry it"
  type        = string
}

variable "account_service_client_id" {
  description = "Account Management's machine client ID (Account's USER_MANAGEMENT_CLIENT_ID)"
  type        = string
}

variable "client_service_client_id" {
  description = "Client Management's machine client ID (Client's CRM_USER_MANAGEMENT_CLIENT_ID)"
  type        = string
}

variable "transaction_service_client_id" {
  description = "Transaction service's machine client ID; a placeholder until that contract exists"
  type        = string
}

variable "notification_sender_address" {
  description = "Verified SES sender for user notifications"
  type        = string
}

variable "verification_secret_id" {
  type = string
}

variable "root_bootstrap_email_secret_id" {
  type    = string
  default = ""
}

variable "worker_desired_count" {
  description = "Dispatcher worker tasks. Two spread across availability zones; the claim protocol makes concurrent dispatchers safe."
  type        = number
  default     = 2
}

variable "dispatchers_on_api" {
  description = "Run the dispatchers on API tasks instead of a worker service. Only for cost-constrained dev environments."
  type        = bool
  default     = false
}

variable "alarm_topic_arn" {
  description = "Optional SNS topic for alarms"
  type        = string
  default     = ""
}

# ---------------------------------------------------------------------------
# Shared audit store (owned by this service, provisioned by CloudFormation)
# ---------------------------------------------------------------------------

data "aws_cloudformation_export" "audit_table_name" {
  name = "${var.shared_audit_stack_name}-SharedAuditTableName"
}

data "aws_cloudformation_export" "audit_access_policy" {
  name = "${var.shared_audit_stack_name}-UserManagementSharedAuditAccessPolicyArn"
}

resource "aws_iam_role_policy_attachment" "shared_audit" {
  role       = var.task_role_name
  policy_arn = data.aws_cloudformation_export.audit_access_policy.value
}

# ---------------------------------------------------------------------------
# Database
# ---------------------------------------------------------------------------

resource "aws_rds_cluster" "user" {
  cluster_identifier          = "${var.legal_entity}-user"
  engine                      = "aurora-postgresql"
  engine_mode                 = "provisioned"
  database_name               = "user_management"
  master_username             = "user_admin"
  manage_master_user_password = true
  storage_encrypted           = true
  db_subnet_group_name        = aws_db_subnet_group.user.name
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

resource "aws_db_subnet_group" "user" {
  name       = "${var.legal_entity}-user"
  subnet_ids = var.private_subnet_ids
}

resource "aws_rds_cluster_instance" "user" {
  count               = 2
  identifier          = "${var.legal_entity}-user-${count.index}"
  cluster_identifier  = aws_rds_cluster.user.id
  instance_class      = "db.serverless"
  engine              = aws_rds_cluster.user.engine
  publicly_accessible = false
}

# ---------------------------------------------------------------------------
# Services
# ---------------------------------------------------------------------------

locals {
  environment = {
    AWS_REGION                            = var.region
    LEGAL_ENTITY_ID                       = var.legal_entity
    DB_URL                                = "jdbc:postgresql://${aws_rds_cluster.user.endpoint}:5432/user_management?sslmode=require"
    DB_USERNAME                           = "user_admin"
    AUDIT_TABLE_NAME                      = data.aws_cloudformation_export.audit_table_name.value
    COGNITO_ISSUER_URI                    = var.cognito_issuer_uri
    COGNITO_USER_POOL_ID                  = var.cognito_user_pool_id
    COGNITO_HUMAN_CLIENT_ID               = var.cognito_human_client_id
    COGNITO_ACCOUNT_SERVICE_CLIENT_ID     = var.account_service_client_id
    COGNITO_CLIENT_SERVICE_CLIENT_ID      = var.client_service_client_id
    COGNITO_TRANSACTION_SERVICE_CLIENT_ID = var.transaction_service_client_id
    NOTIFICATION_SENDER_ADDRESS           = var.notification_sender_address
    VERIFICATION_SECRET_ID                = var.verification_secret_id
    ROOT_BOOTSTRAP_EMAIL_SECRET_ID        = var.root_bootstrap_email_secret_id
  }

  secrets = {
    DB_PASSWORD = "${aws_rds_cluster.user.master_user_secret[0].secret_arn}:password::"
  }

  dispatchers = {
    AUDIT_DISPATCHER_ENABLED        = "true"
    IDENTITY_DISPATCHER_ENABLED     = "true"
    NOTIFICATION_DISPATCHER_ENABLED = "true"
  }
}

module "api" {
  source = "../../../infra/terraform/modules/crm-ecs-service"

  name                    = "user-management"
  container_name          = "user"
  legal_entity            = var.legal_entity
  region                  = var.region
  ecs_cluster_name        = var.ecs_cluster_name
  vpc_id                  = var.vpc_id
  subnet_ids              = var.private_subnet_ids
  app_security_group_id   = var.app_security_group_id
  task_execution_role_arn = var.task_execution_role_arn
  task_role_arn           = var.task_role_arn
  image                   = var.image
  environment             = var.dispatchers_on_api ? merge(local.environment, local.dispatchers) : local.environment
  secrets                 = local.secrets

  load_balancer = {
    subnet_ids                        = var.alb_subnet_ids
    certificate_arn                   = var.certificate_arn
    allowed_caller_security_group_ids = var.allowed_caller_security_group_ids
    private_zone_id                   = var.private_zone_id
    dns_name                          = var.service_dns_name
  }
}

module "worker" {
  count  = var.dispatchers_on_api ? 0 : 1
  source = "../../../infra/terraform/modules/crm-ecs-service"

  name                    = "user-management-worker"
  container_name          = "user-worker"
  legal_entity            = var.legal_entity
  region                  = var.region
  ecs_cluster_name        = var.ecs_cluster_name
  vpc_id                  = var.vpc_id
  subnet_ids              = var.private_subnet_ids
  app_security_group_id   = var.app_security_group_id
  task_execution_role_arn = var.task_execution_role_arn
  task_role_arn           = var.task_role_arn
  image                   = var.image
  cpu                     = 256
  memory                  = 512
  environment             = merge(local.environment, local.dispatchers)
  secrets                 = local.secrets
  desired_count           = var.worker_desired_count
  autoscaling             = null
  load_balancer           = null
}

# Without a running dispatcher no audit, identity or notification work leaves the outboxes.
# Nothing is lost (the outboxes are durable), but it is silent, so alarm on it.
resource "aws_cloudwatch_metric_alarm" "worker_not_running" {
  count               = var.dispatchers_on_api ? 0 : 1
  alarm_name          = "${var.legal_entity}-user-management-worker-not-running"
  alarm_description   = "No User Management dispatcher worker task is running; outbox delivery has stopped"
  namespace           = "ECS/ContainerInsights"
  metric_name         = "RunningTaskCount"
  statistic           = "Minimum"
  period              = 60
  evaluation_periods  = 3
  comparison_operator = "LessThanThreshold"
  threshold           = 1
  treat_missing_data  = "breaching"
  alarm_actions       = var.alarm_topic_arn == "" ? [] : [var.alarm_topic_arn]
  ok_actions          = var.alarm_topic_arn == "" ? [] : [var.alarm_topic_arn]

  dimensions = {
    ClusterName = var.ecs_cluster_name
    ServiceName = module.worker[0].service_name
  }
}

# ---------------------------------------------------------------------------
# Outputs
# ---------------------------------------------------------------------------

output "service_url" {
  description = "Value for Account's USER_SERVICE_URL and Client's CRM_USER_MANAGEMENT_BASE_URL"
  value       = module.api.service_url
}

output "worker_service_name" {
  value = var.dispatchers_on_api ? null : module.worker[0].service_name
}
