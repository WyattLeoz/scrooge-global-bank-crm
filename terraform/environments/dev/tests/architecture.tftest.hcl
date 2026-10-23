mock_provider "aws" {
  mock_data "aws_iam_policy_document" {
    defaults = { json = "{\"Version\":\"2012-10-17\",\"Statement\":[]}" }
  }
  mock_data "aws_caller_identity" {
    defaults = { account_id = "123456789012" }
  }
}
mock_provider "aws" {
  alias = "edge"
}
run "default_disposable_environment" {
  command = plan
  assert {
    condition     = module.aurora.configuration.skip_final_snapshot && !module.aurora.configuration.writer_public
    error_message = "Dev must have one private disposable Aurora writer."
  }
  assert {
    condition     = module.aurora.configuration.writer_az != module.aurora.configuration.reader_az && !module.aurora.configuration.reader_public && module.valkey[0].configuration.node_count == 2 && module.valkey[0].configuration.automatic_failover && module.valkey[0].configuration.multi_az
    error_message = "Database and cache replicas must support failover across both AZs."
  }
  assert {
    condition     = length(module.service) == 3 && contains(keys(module.service), "client-request-case-management") && alltrue([for service in module.service : service.configuration.desired_count == 0])
    error_message = "Only User, Client and the case service start by default, initially at zero tasks."
  }
  assert {
    condition     = module.internal_alb.internal && length(aws_sagemaker_endpoint.main) == 0
    error_message = "ALB must be private and expensive GPU inference opt-in."
  }
  assert {
    condition     = length(aws_ecs_task_definition.migration) == 3 && length(aws_secretsmanager_secret.database) == 12
    error_message = "Separate migrations and runtime/migrator secrets are required."
  }
  assert {
    condition     = !contains(keys(data.aws_secretsmanager_secret.operator), "copilot") && !contains(keys(data.aws_secretsmanager_secret.operator), "gmail") && length(data.aws_ecr_repository.model) == 0 && length(module.service) == 3 && alltrue([for service in module.service : service.configuration.suspended])
    error_message = "Default provisioning must skip optional lookups and prevent premature autoscaling."
  }
}

run "start_user_and_client_without_optional_images" {
  command = plan
  variables {
    start_services  = true
    tools_image_tag = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    service_image_tags = {
      user-management                = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      client-management              = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      client-request-case-management = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    }
  }
  assert {
    condition     = length(module.service) == 3 && alltrue([for service in module.service : service.configuration.desired_count == 2]) && contains(module.cognito.human_client.explicit_auth_flows, "ALLOW_USER_PASSWORD_AUTH") && !module.cognito.human_client.generate_secret
    error_message = "The minimal dev release must support the real frontend login and two tasks per enabled service."
  }
}

run "optional_workloads" {
  command = plan
  variables {
    enable_copilot             = true
    enable_model_endpoint      = true
    enable_document_service    = true
    document_access_api_ready  = true
    document_model_version     = "verified-v1"
    document_checkpoint_sha256 = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    service_image_tags = {
      user-management                = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      client-management              = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      meeting-copilot                = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      document-verification          = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      client-request-case-management = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    }
    tools_image_tag    = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    start_services     = true
    model_image_digest = "sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    model_artifact_key = "models/verified.tar.gz"
  }
  assert {
    condition     = length(module.service) == 5 && length(aws_sagemaker_endpoint.main) == 1 && alltrue([for service in module.service : service.configuration.desired_count == 2]) && alltrue([for service in module.service : service.configuration.min_capacity == 2 && service.configuration.max_capacity == 10])
    error_message = "Enabled workloads require two tasks and scaling capacity up to ten."
  }
  assert {
    condition     = !contains(keys(local.service_environment["meeting-copilot"]), "CRM_TRANSACTION_TOKEN_URI")
    error_message = "Absent transaction integration must stay disabled, without partial OAuth settings."
  }
}

run "inference_does_not_enable_unready_document_service" {
  command = plan
  variables {
    enable_model_endpoint = true
    model_image_digest    = "sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    model_artifact_key    = "models/verified.tar.gz"
  }
  assert {
    condition     = length(module.service) == 3 && length(aws_ecs_task_definition.migration) == 3 && length(aws_sagemaker_endpoint.main) == 1
    error_message = "Inference must not activate the unfinished CRM document integration."
  }
}
run "reject_unverified_document_integration" {
  command = plan
  variables {
    enable_document_service = true
  }
  expect_failures = [var.enable_document_service]
}

run "reject_start_without_enabled_images" {
  command = plan
  variables {
    start_services  = true
    tools_image_tag = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
  }
  expect_failures = [var.service_image_tags]
}

run "case_service_gmail_is_opt_in" {
  command = plan
  variables {
    enable_case_gmail = true
  }
  assert {
    condition     = contains(keys(data.aws_secretsmanager_secret.operator), "gmail") && contains(keys(local.extra_secrets["client-request-case-management"]), "CRM_GMAIL_GOOGLE_CLIENT_ID")
    error_message = "Gmail credentials come from the operator/gmail secret only when enabled."
  }
}

run "staff_tokens_carry_client_management_scopes" {
  command = plan
  assert {
    condition     = join(" ", module.cognito.pre_token_scopes) == "client-management/clients.read client-management/clients.write client-management/accounts.read client-management/accounts.write"
    error_message = "Staff sign-in tokens must carry the scopes Client Management requires."
  }
}

run "staff_seed_secret_is_used_only_when_present" {
  command = plan
  override_data {
    target = data.aws_secretsmanager_secrets.staff
    values = { arns = ["arn:aws:secretsmanager:ap-southeast-1:123456789012:secret:scrooge-crm/operator/staff-abc123"] }
  }
  assert {
    condition     = local.service_environment["user-management"]["STAFF_SEED_SECRET_ID"] == "arn:aws:secretsmanager:ap-southeast-1:123456789012:secret:scrooge-crm/operator/staff-abc123"
    error_message = "The bootstrap must be told where the staff list is when the secret exists."
  }
}

run "dev_plans_without_a_staff_secret" {
  command = plan
  override_data {
    target = data.aws_secretsmanager_secrets.staff
    values = { arns = [] }
  }
  assert {
    condition     = !contains(keys(local.service_environment["user-management"]), "STAFF_SEED_SECRET_ID")
    error_message = "Without the staff secret, dev must still plan and simply seed nobody."
  }
}

run "paused_keeps_state_and_stops_paid_compute" {
  command = plan
  variables {
    paused = true
  }
  assert {
    condition     = length(module.network.nat_gateway_ids) == 0 && length(module.valkey) == 0 && module.aurora.configuration.min_capacity == 0
    error_message = "Pausing must remove NAT and cache and let Aurora scale to zero."
  }
  assert {
    condition     = length(module.service) == 3 && alltrue([for service in module.service : service.configuration.desired_count == 0])
    error_message = "Pausing keeps the services defined (and the website address) with no running tasks."
  }
}

run "lake_is_opt_in" {
  command = plan
  assert {
    condition     = length(aws_s3tables_table_bucket.lake) == 0 && length(aws_scheduler_schedule.lake_export) == 0 && length(aws_glue_catalog.s3tables) == 0 && output.deployment.lake_setup_task == null
    error_message = "Without enable_lake there is no table bucket, schedule, catalog or setup task."
  }
}

run "lake_exports_on_a_schedule_once_started" {
  command = plan
  variables {
    enable_lake     = true
    start_services  = true
    tools_image_tag = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    service_image_tags = {
      user-management                = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      client-management              = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      client-request-case-management = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      lake-exporter                  = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    }
  }
  assert {
    condition     = aws_scheduler_schedule.lake_export["enabled"].state == "ENABLED" && aws_scheduler_schedule.lake_export["enabled"].schedule_expression == "rate(15 minutes)"
    error_message = "A started environment with the lake exports every 15 minutes."
  }
  assert {
    condition     = aws_s3tables_namespace.crm["enabled"].namespace == "crm" && length(aws_secretsmanager_secret.lake) == 2 && length(module.service) == 3
    error_message = "The lake adds its bucket, namespace and two secrets, and none of the CRM services."
  }
  assert {
    condition     = aws_ecs_service.lake_agent["enabled"].desired_count == 1 && aws_lb_target_group.lake_agent["enabled"].health_check[0].path == "/api/v1/lake/health" && aws_lb_listener_rule.lake_agent["enabled"].priority == 45
    error_message = "A started environment runs one lake agent behind /api/v1/lake."
  }
}

run "lake_schedule_is_off_while_paused" {
  command = plan
  variables {
    enable_lake = true
    paused      = true
  }
  assert {
    condition     = aws_scheduler_schedule.lake_export["enabled"].state == "DISABLED"
    error_message = "A paused environment has no NAT, so the export schedule must be off."
  }
  assert {
    condition     = aws_ecs_service.lake_agent["enabled"].desired_count == 0
    error_message = "A paused environment runs no lake agent."
  }
}
