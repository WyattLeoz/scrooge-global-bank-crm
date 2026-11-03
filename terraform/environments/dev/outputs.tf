output "deployment" {
  description = "Non-secret contract consumed by the delivery runner."
  value = {
    cluster                    = aws_ecs_cluster.main.name
    subnets                    = module.network.application_subnet_ids
    security_group             = aws_security_group.application.id
    provision_task             = aws_ecs_task_definition.provision.arn
    bootstrap_root_task        = aws_ecs_task_definition.bootstrap_root.arn
    seed_demo_task             = aws_ecs_task_definition.seed_demo.arn
    runtime_keys_task          = aws_ecs_task_definition.runtime_keys.arn
    lake_setup_task            = var.enable_lake ? aws_ecs_task_definition.lake_setup["enabled"].arn : null
    lake_agent_service         = var.enable_lake ? aws_ecs_service.lake_agent["enabled"].name : null
    alb_target_protocol        = var.alb_target_protocol
    notetaker_services         = var.enable_notetaker ? [aws_ecs_service.notetaker_transcription["enabled"].name, aws_ecs_service.vexa["enabled"].name] : []
    previous_release_parameter = aws_ssm_parameter.previous_release.name
    migration_tasks = {
      for name, task in aws_ecs_task_definition.migration : name => task.arn
    }

    service_tasks          = { for name, service in module.service : name => service.task_definition_arn }
    services               = keys(local.active)
    service_minimum_counts = { for name in keys(local.active) : name => 2 }
    website                = "https://${module.api_edge.domain_name}"
    distribution           = module.api_edge.distribution_id
    frontend_bucket        = aws_s3_bucket.private["frontend"].id
    artifact_bucket        = "${var.project_name}-${data.aws_caller_identity.current.account_id}-frontend-artifacts"
    runtime_config = {
      apiBaseUrl = "/api", awsRegion = var.aws_region, cognitoClientId = module.cognito.human_client.id, cognitoUserPoolId = module.cognito.user_pool_id, environment = "dev"
    }

  }

}

output "aurora_endpoints" {
  description = "Aurora writer endpoint, and the reader endpoint that spreads connections over every reader."
  value       = { writer = module.aurora.endpoint, reader = module.aurora.reader_endpoint }
}
