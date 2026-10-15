output "domain_name" {
  description = "CloudFront domain_name."
  value       = aws_cloudfront_distribution.main.domain_name
}
output "distribution_id" {
  description = "CloudFront distribution_id."
  value       = aws_cloudfront_distribution.main.id
}
output "arn" {
  description = "CloudFront arn."
  value       = aws_cloudfront_distribution.main.arn
}
