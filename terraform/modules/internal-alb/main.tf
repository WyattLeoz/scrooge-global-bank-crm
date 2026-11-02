data "aws_ec2_managed_prefix_list" "cloudfront" {
  name = "com.amazonaws.global.cloudfront.origin-facing"
}

resource "aws_security_group" "ingress" {
  name        = "${var.name}-ingress"
  description = "CloudFront VPC origin to private ALB"
  vpc_id      = var.vpc_id
}

resource "aws_vpc_security_group_ingress_rule" "cloudfront" {
  security_group_id = aws_security_group.ingress.id
  prefix_list_id    = data.aws_ec2_managed_prefix_list.cloudfront.id
  ip_protocol       = "tcp"
  from_port         = 80
  to_port           = 80
}

resource "aws_vpc_security_group_egress_rule" "ingress" {
  security_group_id            = aws_security_group.ingress.id
  referenced_security_group_id = var.application_security_group_id
  ip_protocol                  = "tcp"
  from_port                    = 8080
  to_port                      = 8080
}

# The ALB reaches each service over HTTPS on 8443, with a certificate the task makes when it starts. The
# 8080 rule stays until the HTTP target groups are retired in a later change.
resource "aws_vpc_security_group_egress_rule" "ingress_tls" {
  security_group_id            = aws_security_group.ingress.id
  referenced_security_group_id = var.application_security_group_id
  ip_protocol                  = "tcp"
  from_port                    = 8443
  to_port                      = 8443
}

resource "aws_lb" "main" {
  name               = var.name
  internal           = true
  load_balancer_type = "application"
  subnets            = var.subnet_ids
  security_groups    = [aws_security_group.ingress.id]
}

resource "aws_lb_listener" "main" {
  load_balancer_arn = aws_lb.main.arn
  port              = 80
  protocol          = "HTTP"
  default_action {
    type = "fixed-response"
    fixed_response {
      content_type = "application/json"
      message_body = "{\"status\":404,\"title\":\"Route unavailable\"}"
      status_code  = "404"
    }

  }

}

# A new task counts as healthy after two passes 10 s apart (about 20 s, against 90 s with the defaults),
# which shortens every rollout. Three failures still take it out of service.
locals {
  health_check = { interval = 10, timeout = 5, healthy_threshold = 2, unhealthy_threshold = 3 }
}

resource "aws_lb_target_group" "service" {
  for_each             = var.services
  name_prefix          = "crm-"
  port                 = 8080
  protocol             = "HTTP"
  target_type          = "ip"
  vpc_id               = var.vpc_id
  deregistration_delay = 30
  health_check {
    path                = "/actuator/health/readiness"
    matcher             = "200"
    interval            = local.health_check.interval
    timeout             = local.health_check.timeout
    healthy_threshold   = local.health_check.healthy_threshold
    unhealthy_threshold = local.health_check.unhealthy_threshold
  }

}

# HTTPS to the task. The ALB does not validate target certificates, so the task's self-signed one is
# enough; with no HTTPS listener the ALB offers TLS 1.2 to targets.
resource "aws_lb_target_group" "service_tls" {
  for_each             = var.services
  name_prefix          = "crmt-"
  port                 = 8443
  protocol             = "HTTPS"
  target_type          = "ip"
  vpc_id               = var.vpc_id
  deregistration_delay = 30
  health_check {
    protocol            = "HTTPS"
    path                = "/actuator/health/readiness"
    matcher             = "200"
    interval            = local.health_check.interval
    timeout             = local.health_check.timeout
    healthy_threshold   = local.health_check.healthy_threshold
    unhealthy_threshold = local.health_check.unhealthy_threshold
  }

}

locals {
  # Every rule forwards to both groups by weight, so both stay associated with the load balancer, which
  # ECS requires of every target group a service registers with. Only the active one gets traffic.
  tls_weight  = var.target_protocol == "https" ? 1 : 0
  http_weight = 1 - local.tls_weight
  active      = var.target_protocol == "https" ? aws_lb_target_group.service_tls : aws_lb_target_group.service
}

resource "aws_lb_listener_rule" "service" {
  for_each     = var.services
  listener_arn = aws_lb_listener.main.arn
  priority     = var.routes[each.key].priority
  action {
    type = "forward"
    forward {
      target_group {
        arn    = aws_lb_target_group.service[each.key].arn
        weight = local.http_weight
      }
      target_group {
        arn    = aws_lb_target_group.service_tls[each.key].arn
        weight = local.tls_weight
      }
    }
  }

  condition {
    path_pattern {
      values = var.routes[each.key].paths
    }

  }

}

resource "aws_lb_listener_rule" "additional" {
  for_each = {
    for name, route in var.additional_routes : name => route
    if contains(var.services, route.service)
  }
  listener_arn = aws_lb_listener.main.arn
  priority     = each.value.priority
  action {
    type = "forward"
    forward {
      target_group {
        arn    = aws_lb_target_group.service[each.value.service].arn
        weight = local.http_weight
      }
      target_group {
        arn    = aws_lb_target_group.service_tls[each.value.service].arn
        weight = local.tls_weight
      }
    }
  }
  condition {
    path_pattern {
      values = each.value.paths
    }
  }
}

resource "aws_lb_listener_rule" "current_user" {
  listener_arn = aws_lb_listener.main.arn
  priority     = 21
  action {
    type = "forward"
    forward {
      target_group {
        arn    = aws_lb_target_group.service["user-management"].arn
        weight = local.http_weight
      }
      target_group {
        arn    = aws_lb_target_group.service_tls["user-management"].arn
        weight = local.tls_weight
      }
    }
  }
  condition {
    path_pattern {
      values = ["/api/v1/me", "/api/v1/me/*"]
    }
  }
}

