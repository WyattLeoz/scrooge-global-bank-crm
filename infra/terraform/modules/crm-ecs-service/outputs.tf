output "service_name" {
  value = aws_ecs_service.this.name
}

output "service_url" {
  description = "Base URL other services use to call this one, or null for a worker."
  value       = local.load_balanced ? "https://${var.load_balancer.dns_name}" : null
}

output "load_balancer_security_group_id" {
  value = local.load_balanced ? aws_security_group.alb[0].id : null
}

output "log_group_name" {
  value = aws_cloudwatch_log_group.this.name
}
