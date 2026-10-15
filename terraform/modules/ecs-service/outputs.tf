output "task_definition_arn" {
  description = "Task revision consumed by the release runner."
  value       = aws_ecs_task_definition.service.arn
}
output "task_role_arn" {
  description = "Task role reused by root bootstrap."
  value       = aws_iam_role.service.arn
}
output "container_definitions" {
  description = "Rendered application configuration reused by root bootstrap."
  value       = aws_ecs_task_definition.service.container_definitions
}
output "configuration" {
  description = "Staged activation and autoscaling configuration."
  value = {
    desired_count = aws_ecs_service.main.desired_count
    min_capacity  = aws_appautoscaling_target.service.min_capacity
    max_capacity  = aws_appautoscaling_target.service.max_capacity
    suspended     = aws_appautoscaling_target.service.suspended_state[0].dynamic_scaling_out_suspended
  }
}
