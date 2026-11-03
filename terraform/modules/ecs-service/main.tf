locals {
  tls_port = 8443
  # Always the HTTP group; the HTTPS group too once the running tasks listen on 8443. ECS keeps both
  # registered, and the listener's weights decide which one gets traffic.
  load_balancers = concat([{ target_group_arn = var.target_group_arn, container_port = 8080 }],
  var.target_protocol == "http" ? [] : [{ target_group_arn = var.tls_target_group_arn, container_port = local.tls_port }])
  # The configured definition. Consumers such as the root bootstrap task copy this,
  # not the resource attribute: AWS adds defaults (hostPort, mountPoints...) to the
  # stored value, which changes mid-apply whenever the image changes.
  container_definitions = jsonencode([{
    name      = var.service_name
    image     = var.image
    essential = true
    # 8080: plain HTTP for Cloud Map callers (and the ALB until the HTTPS groups take over). 8443: HTTPS
    # for the ALB only, with a certificate the container makes at start when CRM_ALB_TLS_PORT is set.
    portMappings = [{ containerPort = 8080, protocol = "tcp" }, { containerPort = local.tls_port, protocol = "tcp" }]
    environment  = [for name, value in merge(var.environment, { CRM_ALB_TLS_PORT = tostring(local.tls_port) }) : { name = name, value = value }]
    secrets      = var.secrets
    logConfiguration = {
      logDriver = "awslogs"
      options   = { awslogs-group = var.log_group_name, awslogs-region = var.aws_region, awslogs-stream-prefix = "app" }
    }
  }])
}

resource "aws_iam_role" "service" {
  name               = "${var.name_prefix}-${var.service_name}"
  assume_role_policy = var.trust_policy_json
}

resource "aws_iam_role_policy" "service" {
  role   = aws_iam_role.service.id
  policy = var.task_policy_json
}

resource "aws_service_discovery_service" "main" {
  name = var.service_name
  dns_config {
    namespace_id = var.namespace_id
    dns_records {
      type = "A"
      ttl  = 10
    }

    routing_policy = "MULTIVALUE"
  }
}

resource "aws_ecs_task_definition" "service" {
  family                   = "${var.name_prefix}-${var.service_name}"
  cpu                      = 512
  memory                   = 1024
  network_mode             = "awsvpc"
  requires_compatibilities = ["FARGATE"]
  execution_role_arn       = var.execution_role_arn
  task_role_arn            = aws_iam_role.service.arn
  container_definitions    = local.container_definitions
}

resource "aws_ecs_service" "main" {
  name                              = var.service_name
  cluster                           = var.cluster.id
  task_definition                   = aws_ecs_task_definition.service.arn
  desired_count                     = var.start_services ? 2 : 0
  availability_zone_rebalancing     = "ENABLED"
  launch_type                       = "FARGATE"
  platform_version                  = "1.4.0"
  health_check_grace_period_seconds = 180
  deployment_circuit_breaker {
    enable   = true
    rollback = true
  }

  network_configuration {
    assign_public_ip = false
    subnets          = var.subnet_ids
    security_groups  = var.security_group_ids
  }

  dynamic "load_balancer" {
    for_each = local.load_balancers
    content {
      target_group_arn = load_balancer.value.target_group_arn
      container_name   = var.service_name
      container_port   = load_balancer.value.container_port
    }
  }

  service_registries {
    registry_arn = aws_service_discovery_service.main.arn
  }

  depends_on = [aws_iam_role_policy.service]
  lifecycle {
    # The runner owns staged activation; Application Auto Scaling owns live capacity.
    ignore_changes = [task_definition, desired_count]
  }
}

resource "aws_appautoscaling_target" "service" {
  min_capacity       = var.start_services ? 2 : 0
  max_capacity       = 10
  resource_id        = "service/${var.cluster.name}/${aws_ecs_service.main.name}"
  scalable_dimension = "ecs:service:DesiredCount"
  service_namespace  = "ecs"
  suspended_state {
    dynamic_scaling_in_suspended  = !var.start_services
    dynamic_scaling_out_suspended = !var.start_services
    scheduled_scaling_suspended   = !var.start_services
  }
}

# Three target-tracking policies: ECS scales out when any one asks for more tasks, and in only when all allow it.
locals {
  scaling_policies = {
    cpu      = { metric = "ECSServiceAverageCPUUtilization", target = 60, label = null }
    memory   = { metric = "ECSServiceAverageMemoryUtilization", target = 70, label = null }
    requests = { metric = "ALBRequestCountPerTarget", target = var.requests_per_target, label = var.request_count_resource_label }
  }
}

resource "aws_appautoscaling_policy" "service" {
  for_each           = local.scaling_policies
  name               = "${var.name_prefix}-${var.service_name}-${each.key}"
  policy_type        = "TargetTrackingScaling"
  resource_id        = aws_appautoscaling_target.service.resource_id
  scalable_dimension = aws_appautoscaling_target.service.scalable_dimension
  service_namespace  = aws_appautoscaling_target.service.service_namespace
  target_tracking_scaling_policy_configuration {
    target_value       = each.value.target
    scale_in_cooldown  = 300
    scale_out_cooldown = 60
    predefined_metric_specification {
      predefined_metric_type = each.value.metric
      resource_label         = each.value.label
    }
  }
}

moved {
  from = aws_appautoscaling_policy.cpu
  to   = aws_appautoscaling_policy.service["cpu"]
}
