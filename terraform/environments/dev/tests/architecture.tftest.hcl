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
    condition     = module.aurora.configuration.writer_az != module.aurora.configuration.reader_az && !module.aurora.configuration.reader_public && module.valkey.configuration.node_count == 2 && module.valkey.configuration.automatic_failover && module.valkey.configuration.multi_az
    error_message = "Database and cache replicas must support failover across both AZs."
  }
  assert {
    condition     = length(module.service) == 2 && alltrue([for service in module.service : service.configuration.desired_count == 0])
    error_message = "Only User and Client start by default, initially at zero tasks."
  }
  assert {
    condition     = module.internal_alb.internal && length(aws_sagemaker_endpoint.main) == 0
    error_message = "ALB must be private and expensive GPU inference opt-in."
  }
  assert {
    condition     = length(aws_ecs_task_definition.migration) == 2 && length(aws_secretsmanager_secret.database) == 12
    error_message = "Separate migrations and runtime/migrator secrets are required."
  }
  assert {
    condition     = !contains(keys(data.aws_secretsmanager_secret.operator), "copilot") && length(data.aws_ecr_repository.model) == 0 && length(module.service) == 2 && alltrue([for service in module.service : service.configuration.suspended])
    error_message = "Default provisioning must skip optional lookups and prevent premature autoscaling."
  }
}

run "start_user_and_client_without_optional_images" {
  command = plan
  variables {
    start_services  = true
    tools_image_tag = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    service_image_tags = {
      user-management   = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      client-management = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    }
  }
  assert {
    condition     = length(module.service) == 2 && alltrue([for service in module.service : service.configuration.desired_count == 2]) && contains(module.cognito.human_client.explicit_auth_flows, "ALLOW_USER_PASSWORD_AUTH") && !module.cognito.human_client.generate_secret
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
      user-management       = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      client-management     = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      meeting-copilot       = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      document-verification = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    }
    tools_image_tag    = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    start_services     = true
    model_image_digest = "sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    model_artifact_key = "models/verified.tar.gz"
  }
  assert {
    condition     = length(module.service) == 4 && length(aws_sagemaker_endpoint.main) == 1 && alltrue([for service in module.service : service.configuration.desired_count == 2]) && alltrue([for service in module.service : service.configuration.min_capacity == 2 && service.configuration.max_capacity == 10])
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
    condition     = length(module.service) == 2 && length(aws_ecs_task_definition.migration) == 2 && length(aws_sagemaker_endpoint.main) == 1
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
