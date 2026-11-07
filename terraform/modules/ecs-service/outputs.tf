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
  value       = local.container_definitions
}
output "configuration" {
  description = "Staged activation and autoscaling configuration."
  value = {
    desired_count = aws_ecs_service.main.desired_count
    min_capacity  = aws_appautoscaling_target.service.min_capacity
    max_capacity  = aws_appautoscaling_target.service.max_capacity
    suspended     = aws_appautoscaling_target.service.suspended_state[0].dynamic_scaling_out_suspended
    cpu           = aws_ecs_task_definition.service.cpu
    memory        = aws_ecs_task_definition.service.memory
  }
}

output "load_balancers" {
  description = "Target groups and container ports the service registers its tasks with."
  value       = [for item in aws_ecs_service.main.load_balancer : { target_group_arn = item.target_group_arn, container_port = item.container_port }]
}

output "scaling_policies" {
  description = "Target-tracking policies by name, with their metric and target."
  value = { for name, policy in aws_appautoscaling_policy.service : name => {
    metric = one(one(policy.target_tracking_scaling_policy_configuration).predefined_metric_specification).predefined_metric_type
    target = one(policy.target_tracking_scaling_policy_configuration).target_value
  } }
}
