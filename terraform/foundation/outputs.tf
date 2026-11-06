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

output "ses_sender_email" {
  description = "SES sender address; keep operator/sender-address configured with this value."
  value       = aws_sesv2_email_identity.sender.email_identity
}

output "ses_sender_identity_arn" {
  description = "ARN of the persistent SES sender identity."
  value       = aws_sesv2_email_identity.sender.arn
}

output "ses_sender_verified" {
  description = "Whether SES reported the sender verified at the last Terraform refresh."
  value       = aws_sesv2_email_identity.sender.verified_for_sending_status
}

output "site_zone_id" {
  description = "Public Route 53 zone for site_domain; dev adds its alias records here."
  value       = aws_route53_zone.site.zone_id
}

output "site_name_servers" {
  description = "Nameservers of the site zone, which the registration now points to."
  value       = aws_route53_zone.site.name_servers
}

output "site_certificate_arn" {
  description = "Validated us-east-1 certificate for site_domain and its subdomains, for CloudFront."
  value       = aws_acm_certificate_validation.site.certificate_arn
}
