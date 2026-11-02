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
  name_prefix        = local.name
  tags               = local.tags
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
}

module "valkey" {
  # Nothing reads the cache yet; it is removed while dev is paused.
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
  website_url  = "https://${module.api_edge.domain_name}"
  kms_key_arn  = aws_kms_key.main.arn
}

module "queue" {
  source                     = "../../modules/sqs"
  for_each                   = toset(["notifications", "audit"])
  name                       = "${local.name}-${each.key}"
  kms_key_arn                = each.key == "audit" ? aws_kms_key.main.arn : null
  eventbridge_rule_arns      = each.key == "audit" ? [aws_cloudwatch_event_rule.audit.arn] : []
  source_account_id          = each.key == "audit" ? data.aws_caller_identity.current.account_id : null
  visibility_timeout_seconds = each.key == "audit" ? 600 : 300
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
  target_protocol               = var.alb_target_protocol
}

module "api_edge" {
  source     = "../../modules/api-edge"
  providers  = { aws = aws, aws.edge = aws.edge }
  name       = local.name
  alb_origin = module.internal_alb.origin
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
  execution_role_arn   = aws_iam_role.execution.arn
  namespace_id         = aws_service_discovery_private_dns_namespace.main.id
  cluster              = { id = aws_ecs_cluster.main.id, name = aws_ecs_cluster.main.name }
  subnet_ids           = module.network.application_subnet_ids
  security_group_ids   = [aws_security_group.application.id]
  target_group_arn     = module.internal_alb.http_target_groups[each.key].arn
  tls_target_group_arn = module.internal_alb.tls_target_groups[each.key].arn
  target_protocol      = var.alb_target_protocol
  start_services       = var.start_services
  image                = "${data.aws_ecr_repository.service[each.key].repository_url}:${lookup(var.service_image_tags, each.key, "unpublished")}"
  environment          = merge(local.common_environment, local.service_environment[each.key])
  secrets = concat([for field, name in local.database_environment[each.key] : {
    name = name, valueFrom = "${aws_secretsmanager_secret.database["${each.key}/app"].arn}:${field}::"
  }], [for name, arn in local.extra_secrets[each.key] : { name = name, valueFrom = arn }])
  log_group_name = aws_cloudwatch_log_group.task[each.key].name
  aws_region     = var.aws_region
  depends_on     = [aws_iam_role_policy.execution, aws_iam_role_policy_attachment.execution]
}
