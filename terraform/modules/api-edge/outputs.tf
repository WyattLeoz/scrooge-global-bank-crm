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
