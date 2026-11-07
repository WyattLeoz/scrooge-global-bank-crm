# Environment data sources and child-module composition.

data "aws_caller_identity" "current" {
}

data "aws_ecr_repository" "service" {
  for_each = local.active
  name     = "${var.project_name}/${each.key}"
}

data "aws_ecr_repository" "database_tools" {
  name = "${var.project_name}/database-tools"
}

# Optional Agent/Admin list seeded on a fresh environment. Looked up by name so dev still plans
# before the foundation creates the secret.
data "aws_secretsmanager_secrets" "staff" {
  filter {
    name   = "name"
    values = ["${var.project_name}/operator/staff"]
  }
}

data "aws_secretsmanager_secret" "operator" {
  for_each = toset(concat(["root-email", "sender-address"], var.enable_case_gmail ? ["gmail"] : []))
  name     = "${var.project_name}/operator/${each.key}"
}

module "network" {
  source             = "../../modules/network"
  nat_enabled        = !var.paused
  availability_zones = var.availability_zones
  # Stable offsets by name, so a rebuild in another region gets the same CIDR layout.
  availability_zone_offsets = { for index, zone in sort(var.availability_zones) : zone => index }
  # Bedrock calls (Case Desk, the lake agent) go through PrivateLink, not NAT. None while paused: nothing runs.
  interface_endpoints               = var.paused ? [] : concat(["bedrock-runtime"], var.enable_interface_endpoints ? local.optional_interface_endpoints : [])
  endpoint_client_security_group_id = aws_security_group.application.id
  name_prefix                       = local.name
  tags                              = local.tags
}

module "aurora" {
  source                        = "../../modules/aurora"
  name                          = local.name
  vpc_id                        = module.network.vpc_id
  subnet_ids                    = module.network.data_subnet_ids
  application_security_group_id = aws_security_group.application.id
  kms_key_arn                   = aws_kms_key.main.arn
  engine_version                = var.aurora_engine_version
  min_capacity                  = var.paused ? 0 : 0.5
  availability_zones            = sort(var.availability_zones)
  backup_retention_period       = var.aurora_backup_retention_days
  deletion_protection           = var.aurora_deletion_protection
  skip_final_snapshot           = !var.aurora_final_snapshot
  snapshot_identifier           = var.aurora_restore_snapshot
  # Paused dev removes any reader Aurora Auto Scaling added.
  max_readers = var.paused ? 1 : var.aurora_max_readers
}

module "valkey" {
  # Client Management caches transaction history pages here (CRM_VALKEY_HOST); removed while dev is paused,
  # when nothing runs to use it.
  count                         = var.paused ? 0 : 1
  source                        = "../../modules/valkey"
  name                          = local.name
  vpc_id                        = module.network.vpc_id
  subnet_ids                    = module.network.data_subnet_ids
  application_security_group_id = aws_security_group.application.id
  kms_key_arn                   = aws_kms_key.main.arn
  availability_zones            = sort(var.availability_zones)
}

module "cognito" {
  source         = "../../modules/cognito"
  name           = local.name
  account_id     = data.aws_caller_identity.current.account_id
  machine_scopes = local.machine_scopes
  # Client Management requires these on every staff request.
  human_scopes = ["client-management/clients.read", "client-management/clients.write", "client-management/accounts.read", "client-management/accounts.write", "engagement-outreach/outreach.read", "engagement-outreach/outreach.write"]
  website_url  = local.website_url
  kms_key_arn  = aws_kms_key.main.arn
}

# Keyed by name so the audit queue keeps its state address; the unused notifications queue was removed.
module "queue" {
  source                     = "../../modules/sqs"
  for_each                   = toset(["audit"])
  name                       = "${local.name}-${each.key}"
  kms_key_arn                = aws_kms_key.main.arn
  eventbridge_rule_arns      = [aws_cloudwatch_event_rule.audit.arn]
  source_account_id          = data.aws_caller_identity.current.account_id
  visibility_timeout_seconds = 600
}

module "internal_alb" {
  source                        = "../../modules/internal-alb"
  name                          = local.name
  vpc_id                        = module.network.vpc_id
  subnet_ids                    = module.network.application_subnet_ids
  application_security_group_id = aws_security_group.application.id
  services                      = toset(keys(local.active))
  routes                        = local.routes
  additional_routes             = local.additional_routes
}

module "api_edge" {
  source     = "../../modules/api-edge"
  providers  = { aws = aws, aws.edge = aws.edge }
  name       = local.name
  alb_origin = module.internal_alb.origin
  # Off: this account's service control policy denies CloudWatch Logs in us-east-1.
  enable_waf_logging = var.enable_waf_logging
  aliases            = var.site_domain == "" ? [] : [var.site_domain]
  certificate_arn    = var.site_domain == "" ? null : data.aws_acm_certificate.site["enabled"].arn
  frontend_bucket = {
    id                          = aws_s3_bucket.private["frontend"].id
    arn                         = aws_s3_bucket.private["frontend"].arn
    bucket_regional_domain_name = aws_s3_bucket.private["frontend"].bucket_regional_domain_name
  }
}

module "service" {
  source            = "../../modules/ecs-service"
  for_each          = local.active
  name_prefix       = local.name
  service_name      = each.key
  trust_policy_json = data.aws_iam_policy_document.tasks.json
  task_policy_json = jsonencode({
    Version = "2012-10-17", Statement = concat(local.service_policy[each.key], [{
      Effect = "Allow", Action = ["kms:Decrypt", "kms:GenerateDataKey"], Resource = [aws_kms_key.main.arn]
    }])
  })
  execution_role_arn = aws_iam_role.execution.arn
  namespace_id       = aws_service_discovery_private_dns_namespace.main.id
  cluster            = { id = aws_ecs_cluster.main.id, name = aws_ecs_cluster.main.name }
  subnet_ids         = module.network.application_subnet_ids
  security_group_ids = [aws_security_group.application.id]
  target_group_arn   = module.internal_alb.target_groups[each.key].arn
  # Request-count scaling follows the HTTPS target group the listener sends this service's traffic to.
  request_count_resource_label = "${module.internal_alb.arn_suffix}/${module.internal_alb.target_groups[each.key].arn_suffix}"
  start_services               = var.start_services
  image                        = "${data.aws_ecr_repository.service[each.key].repository_url}:${lookup(var.service_image_tags, each.key, "unpublished")}"
  environment                  = merge(local.common_environment, local.service_environment[each.key])
  secrets = concat([for field, name in local.database_environment[each.key] : {
    name = name, valueFrom = "${aws_secretsmanager_secret.database["${each.key}/app"].arn}:${field}::"
  }], [for name, arn in local.extra_secrets[each.key] : { name = name, valueFrom = arn }])
  log_group_name = aws_cloudwatch_log_group.task[each.key].name
  cpu            = try(local.service_task_size[each.key].cpu, 512)
  memory         = try(local.service_task_size[each.key].memory, 1024)
  aws_region     = var.aws_region
  depends_on     = [aws_iam_role_policy.execution, aws_iam_role_policy_attachment.execution]
}
