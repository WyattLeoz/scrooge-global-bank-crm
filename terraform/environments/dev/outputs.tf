output "cognito_user_pool_id" {
  description = "ID of the dev Cognito user pool."
  value       = aws_cognito_user_pool.main.id
}

output "aurora_engine_version" {
  description = "Aurora PostgreSQL engine version selected from the regional catalogue."
  value       = data.aws_rds_engine_version.aurora_postgresql.version_actual
}

output "cognito_token_endpoint" {
  description = "OAuth token endpoint for machine-to-machine clients."
  value       = "https://${aws_cognito_user_pool_domain.main.domain}.auth.${var.aws_region}.amazoncognito.com/oauth2/token"
}

output "ecr_repository_url" {
  description = "Repository URL for the User Management image."
  value       = data.aws_ecr_repository.user_management.repository_url
}

output "ecs_cluster_name" {
  description = "Name of the dev ECS cluster."
  value       = aws_ecs_cluster.main.name
}

output "user_management_service_name" {
  description = "Name of the User Management ECS service."
  value       = aws_ecs_service.user_management.name
}
