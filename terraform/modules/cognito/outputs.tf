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


output "pre_token_scopes" {
  description = "Scopes the pre token generation trigger adds to staff access tokens."
  value       = var.human_scopes
}
