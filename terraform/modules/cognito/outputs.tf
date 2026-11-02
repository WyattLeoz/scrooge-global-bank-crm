output "user_pool_id" {
  description = "User pool ID."
  value       = aws_cognito_user_pool.main.id
}


output "user_pool_arn" {
  description = "User pool ARN."
  value       = aws_cognito_user_pool.main.arn
}


output "domain" {
  description = "Pool domain prefix."
  value       = aws_cognito_user_pool_domain.main.domain
}


output "human_client" {
  description = "Public app client identifiers and allowed flows."
  value       = { id = aws_cognito_user_pool_client.human.id, explicit_auth_flows = aws_cognito_user_pool_client.human.explicit_auth_flows, generate_secret = aws_cognito_user_pool_client.human.generate_secret }
}


output "machine_client_ids" {
  description = "Machine client IDs, never secrets."
  value       = { for name, client in aws_cognito_user_pool_client.machine : name => client.id }
}


output "machine_client_secrets" {
  description = "Machine client secrets, for the root module to store in Secrets Manager. Already in state through the client resources."
  value       = { for name, client in aws_cognito_user_pool_client.machine : name => client.client_secret }
  sensitive   = true
}


output "pre_token_scopes" {
  description = "Scopes the pre token generation trigger adds to staff access tokens."
  value       = var.human_scopes
}


output "user_activity_log_group" {
  description = "Log group that receives the pool's user-activity (sign-in) events."
  value       = { name = aws_cloudwatch_log_group.user_activity.name, arn = aws_cloudwatch_log_group.user_activity.arn }
}

output "threat_protection" {
  description = "Feature plan and threat protection mode, for tests and operators."
  value       = { tier = aws_cognito_user_pool.main.user_pool_tier, mode = one(aws_cognito_user_pool.main.user_pool_add_ons).advanced_security_mode }
}

output "log_delivery" {
  description = "Event source and level of each log delivery configuration."
  value       = [for item in aws_cognito_log_delivery_configuration.user_activity.log_configurations : { event_source = item.event_source, log_level = item.log_level, log_group_arn = one(item.cloud_watch_logs_configuration).log_group_arn }]
}
