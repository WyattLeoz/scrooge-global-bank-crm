output "ecr_repository_urls" {
  description = "Map of canonical service names to ECR repository URLs."
  value       = { for name, repository in aws_ecr_repository.service : name => repository.repository_url }
}

output "frontend_artifact_bucket_arn" {
  description = "ARN of the private frontend artifact bucket."
  value       = aws_s3_bucket.frontend_artifacts.arn
}

output "frontend_artifact_bucket_name" {
  description = "Name of the private frontend artifact bucket."
  value       = aws_s3_bucket.frontend_artifacts.id
}
