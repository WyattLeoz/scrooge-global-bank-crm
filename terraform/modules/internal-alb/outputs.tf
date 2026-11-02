output "security_group_id" {
  description = "ALB security group."
  value       = aws_security_group.ingress.id
}
output "arn_suffix" {
  description = "ALB metric dimension."
  value       = aws_lb.main.arn_suffix
}
output "internal" {
  description = "Whether the ALB is private."
  value       = aws_lb.main.internal
}
output "target_groups" {
  description = "Listener-ready service targets that currently receive traffic (HTTP or HTTPS, by target_protocol)."
  value       = { for name, target in local.active : name => { arn = target.arn, arn_suffix = target.arn_suffix } }
  depends_on  = [aws_lb_listener_rule.service, aws_lb_listener_rule.current_user, aws_lb_listener_rule.additional]
}
output "http_target_groups" {
  description = "Listener-ready HTTP:8080 service targets."
  value       = { for name, target in aws_lb_target_group.service : name => { arn = target.arn, arn_suffix = target.arn_suffix } }
  depends_on  = [aws_lb_listener_rule.service, aws_lb_listener_rule.current_user, aws_lb_listener_rule.additional]
}
output "tls_target_groups" {
  description = "Listener-ready HTTPS:8443 service targets."
  value       = { for name, target in aws_lb_target_group.service_tls : name => { arn = target.arn, arn_suffix = target.arn_suffix } }
  depends_on  = [aws_lb_listener_rule.service, aws_lb_listener_rule.current_user, aws_lb_listener_rule.additional]
}
output "target_weights" {
  description = "Listener weights of the HTTP and HTTPS target groups."
  value       = { http = local.http_weight, https = local.tls_weight }
}
output "origin" {
  description = "CloudFront origin, independent of ECS tasks."
  value       = { arn = aws_lb.main.arn, dns_name = aws_lb.main.dns_name }
  depends_on  = [aws_lb_listener.main, aws_vpc_security_group_ingress_rule.cloudfront]
}
output "listener_arn" {
  description = "HTTP listener, for routes owned outside this module (such as the optional lake agent)."
  value       = aws_lb_listener.main.arn
}
