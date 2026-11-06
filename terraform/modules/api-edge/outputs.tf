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
output "waf" {
  description = "The web ACL's rule names in priority order, its log group and the headers redacted from its logs."
  value = {
    rules            = [for rule in sort([for item in aws_wafv2_web_acl.main.rule : format("%03d %s", item.priority, item.name)]) : substr(rule, 4, -1)]
    managed_groups   = sort([for item in aws_wafv2_web_acl.main.rule : one(item.statement[0].managed_rule_group_statement).name if length(item.statement[0].managed_rule_group_statement) > 0])
    log_group        = one(aws_cloudwatch_log_group.waf[*].name)
    redacted_headers = local.waf_redacted_headers
    count_only       = { for item in aws_wafv2_web_acl.main.rule : item.name => sort([for override in one(item.statement[0].managed_rule_group_statement).rule_action_override : override.name]) if length(item.statement[0].managed_rule_group_statement) > 0 }
    logged_actions   = sort(flatten([for logging in aws_wafv2_web_acl_logging_configuration.main : [for condition in one(one(logging.logging_filter).filter).condition : one(condition.action_condition).action]]))
  }
}

output "hosted_zone_id" {
  description = "CloudFront's Route 53 zone ID, for alias records pointing at the distribution."
  value       = aws_cloudfront_distribution.main.hosted_zone_id
}

output "viewer" {
  description = "The names the distribution answers for and how it serves TLS to viewers."
  value = {
    aliases                  = sort(tolist(aws_cloudfront_distribution.main.aliases))
    default_certificate      = one(aws_cloudfront_distribution.main.viewer_certificate).cloudfront_default_certificate
    certificate_arn          = one(aws_cloudfront_distribution.main.viewer_certificate).acm_certificate_arn
    ssl_support_method       = one(aws_cloudfront_distribution.main.viewer_certificate).ssl_support_method
    minimum_protocol_version = one(aws_cloudfront_distribution.main.viewer_certificate).minimum_protocol_version
  }
}
