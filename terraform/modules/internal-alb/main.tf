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

resource "aws_lb_target_group" "service" {
  for_each             = var.services
  name_prefix          = "crm-"
  port                 = 8080
  protocol             = "HTTP"
  target_type          = "ip"
  vpc_id               = var.vpc_id
  deregistration_delay = 30
  health_check {
    path    = "/actuator/health/readiness"
    matcher = "200"
  }

}

resource "aws_lb_listener_rule" "service" {
  for_each     = var.services
  listener_arn = aws_lb_listener.main.arn
  priority     = var.routes[each.key].priority
  action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.service[each.key].arn
  }

  condition {
    path_pattern {
      values = var.routes[each.key].paths
    }

  }

}

resource "aws_lb_listener_rule" "current_user" {
  listener_arn = aws_lb_listener.main.arn
  priority     = 21
  action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.service["user-management"].arn
  }
  condition {
    path_pattern {
      values = ["/api/v1/me", "/api/v1/me/*"]
    }
  }
}

resource "aws_lb_listener_rule" "document_unavailable" {
  count        = var.enable_document_service ? 0 : 1
  listener_arn = aws_lb_listener.main.arn
  priority     = 10
  condition {
    path_pattern {
      values = var.routes["document-verification"].paths
    }
  }

  action {
    type = "fixed-response"
    fixed_response {
      content_type = "application/json"
      message_body = "{\"status\":503,\"title\":\"Document inference is disabled\"}"
      status_code  = "503"
    }

  }

}
