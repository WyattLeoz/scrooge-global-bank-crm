# One CRM service on ECS Fargate: task definition, service, logs, optional internal HTTPS
# load balancer and optional CPU auto-scaling. Each microservice instantiates this module
# independently and keeps its own task definition, service, scaling policy and release lifecycle.

locals {
  full_name     = "${var.legal_entity}-${var.name}"
  load_balanced = var.load_balancer != null
}

resource "aws_cloudwatch_log_group" "this" {
  name              = "/ecs/${var.legal_entity}/${var.name}"
  retention_in_days = var.log_retention_days
}

resource "aws_ecs_task_definition" "this" {
  family                   = local.full_name
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = var.cpu
  memory                   = var.memory
  execution_role_arn       = var.task_execution_role_arn
  task_role_arn            = var.task_role_arn
  container_definitions = jsonencode([
    {
      name      = var.container_name
      image     = var.image
      essential = true
      portMappings = [
        {
          containerPort = var.container_port
          protocol      = "tcp"
        }
      ]
      environment = [for key in sort(keys(var.environment)) : { name = key, value = var.environment[key] }]
      secrets     = [for key in sort(keys(var.secrets)) : { name = key, valueFrom = var.secrets[key] }]
      logConfiguration = {
        logDriver = "awslogs"
        options = {
          "awslogs-group"         = aws_cloudwatch_log_group.this.name
          "awslogs-region"        = var.region
          "awslogs-stream-prefix" = var.container_name
        }
      }
      healthCheck = {
        command     = ["CMD-SHELL", "wget -qO- http://localhost:${var.container_port}${var.health_check_path} || exit 1"]
        interval    = 30
        timeout     = 5
        retries     = 3
        startPeriod = 60
      }
    }
  ])
}

resource "aws_ecs_service" "this" {
  name                               = var.name
  cluster                            = var.ecs_cluster_name
  task_definition                    = aws_ecs_task_definition.this.arn
  desired_count                      = var.desired_count
  launch_type                        = "FARGATE"
  deployment_minimum_healthy_percent = 100
  deployment_maximum_percent         = 200
  enable_execute_command             = false
  health_check_grace_period_seconds  = local.load_balanced ? 60 : null

  network_configuration {
    subnets          = var.subnet_ids
    security_groups  = [var.app_security_group_id]
    assign_public_ip = false
  }

  dynamic "load_balancer" {
    for_each = local.load_balanced ? [1] : []
    content {
      target_group_arn = aws_lb_target_group.this[0].arn
      container_name   = var.container_name
      container_port   = var.container_port
    }
  }

  lifecycle {
    # Auto-scaling owns the running count once the service exists.
    ignore_changes = [desired_count]
  }

  depends_on = [aws_lb_listener.https]
}

# ---------------------------------------------------------------------------
# Internal HTTPS load balancer (omitted for workers)
# ---------------------------------------------------------------------------

resource "aws_security_group" "alb" {
  count       = local.load_balanced ? 1 : 0
  name        = "${local.full_name}-alb"
  description = "Internal load balancer for ${var.name}; reachable only from approved callers."
  vpc_id      = var.vpc_id
}

resource "aws_vpc_security_group_ingress_rule" "alb_from_callers" {
  for_each                     = local.load_balanced ? toset(var.load_balancer.allowed_caller_security_group_ids) : toset([])
  security_group_id            = aws_security_group.alb[0].id
  referenced_security_group_id = each.value
  ip_protocol                  = "tcp"
  from_port                    = 443
  to_port                      = 443
  description                  = "HTTPS from an approved caller"
}

resource "aws_vpc_security_group_egress_rule" "alb_to_tasks" {
  count                        = local.load_balanced ? 1 : 0
  security_group_id            = aws_security_group.alb[0].id
  referenced_security_group_id = var.app_security_group_id
  ip_protocol                  = "tcp"
  from_port                    = var.container_port
  to_port                      = var.container_port
  description                  = "Forward to ${var.name} tasks"
}

resource "aws_vpc_security_group_ingress_rule" "tasks_from_alb" {
  count                        = local.load_balanced ? 1 : 0
  security_group_id            = var.app_security_group_id
  referenced_security_group_id = aws_security_group.alb[0].id
  ip_protocol                  = "tcp"
  from_port                    = var.container_port
  to_port                      = var.container_port
  description                  = "From the ${var.name} load balancer"
}

resource "aws_lb" "this" {
  count                      = local.load_balanced ? 1 : 0
  name                       = substr("${local.full_name}-int", 0, 32)
  internal                   = true
  load_balancer_type         = "application"
  subnets                    = var.load_balancer.subnet_ids
  security_groups            = [aws_security_group.alb[0].id]
  drop_invalid_header_fields = true
}

resource "aws_lb_target_group" "this" {
  count       = local.load_balanced ? 1 : 0
  name        = substr("${local.full_name}-tg", 0, 32)
  port        = var.container_port
  protocol    = "HTTP"
  target_type = "ip"
  vpc_id      = var.vpc_id

  health_check {
    path                = var.health_check_path
    matcher             = "200"
    healthy_threshold   = 2
    unhealthy_threshold = 3
    interval            = 15
    timeout             = 5
  }

  deregistration_delay = 30
}

resource "aws_lb_listener" "https" {
  count             = local.load_balanced ? 1 : 0
  load_balancer_arn = aws_lb.this[0].arn
  port              = 443
  protocol          = "HTTPS"
  ssl_policy        = "ELBSecurityPolicy-TLS13-1-2-2021-06"
  certificate_arn   = var.load_balancer.certificate_arn

  default_action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.this[0].arn
  }
}

resource "aws_route53_record" "this" {
  count   = local.load_balanced ? 1 : 0
  zone_id = var.load_balancer.private_zone_id
  name    = var.load_balancer.dns_name
  type    = "A"

  alias {
    name                   = aws_lb.this[0].dns_name
    zone_id                = aws_lb.this[0].zone_id
    evaluate_target_health = true
  }
}

# ---------------------------------------------------------------------------
# CPU target-tracking auto-scaling (omitted for fixed-size workers)
# ---------------------------------------------------------------------------

resource "aws_appautoscaling_target" "this" {
  count              = var.autoscaling != null ? 1 : 0
  max_capacity       = var.autoscaling.max_capacity
  min_capacity       = var.autoscaling.min_capacity
  resource_id        = "service/${var.ecs_cluster_name}/${aws_ecs_service.this.name}"
  scalable_dimension = "ecs:service:DesiredCount"
  service_namespace  = "ecs"
}

resource "aws_appautoscaling_policy" "cpu" {
  count              = var.autoscaling != null ? 1 : 0
  name               = "cpu-${var.autoscaling.cpu_target}"
  policy_type        = "TargetTrackingScaling"
  resource_id        = aws_appautoscaling_target.this[0].resource_id
  scalable_dimension = aws_appautoscaling_target.this[0].scalable_dimension
  service_namespace  = aws_appautoscaling_target.this[0].service_namespace

  target_tracking_scaling_policy_configuration {
    target_value = var.autoscaling.cpu_target

    predefined_metric_specification {
      predefined_metric_type = "ECSServiceAverageCPUUtilization"
    }

    scale_in_cooldown  = 120
    scale_out_cooldown = 30
  }
}
