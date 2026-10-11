output "api_repository_url" {
  value = data.aws_ecr_repository.api.repository_url
}
output "model_repository_url" {
  value = aws_ecr_repository.model.repository_url
}
output "documents_bucket" {
  value = aws_s3_bucket.private["documents"].id
}
output "model_artifacts_bucket" {
  value = aws_s3_bucket.private["model-artifacts"].id
}
output "database_jdbc_url" {
  value = "jdbc:postgresql://${aws_db_instance.tester.address}:5432/document_verification?sslmode=require"
}
output "database_secret_arn" {
  value = aws_db_instance.tester.master_user_secret[0].secret_arn
}
output "tester_secret_arn" {
  value = aws_secretsmanager_secret.tester.arn
}
output "model_endpoint_name" {
  value = try(aws_sagemaker_endpoint.tester[0].name, null)
}

output "api_url" {
  description = "AWS-provided public HTTPS URL; usable after API deployment."
  value       = aws_apigatewayv2_api.api.api_endpoint
}
output "api_log_group" {
  value = aws_cloudwatch_log_group.api.name
}
