resource "aws_ecs_cluster" "main" {
  name = local.name
  setting {
    name  = "containerInsights"
    value = "enabled"
  }

}

resource "aws_service_discovery_private_dns_namespace" "main" {
  name = "crm.local"
  vpc  = module.network.vpc_id
}

resource "aws_security_group" "application" {
  name        = "${local.name}-application"
  description = "Private application and migration tasks"
  vpc_id      = module.network.vpc_id
}

resource "aws_vpc_security_group_egress_rule" "application" {
  security_group_id = aws_security_group.application.id
  cidr_ipv4         = "0.0.0.0/0"
  ip_protocol       = "-1"
}

resource "aws_vpc_security_group_ingress_rule" "internal" {
  security_group_id            = aws_security_group.application.id
  referenced_security_group_id = aws_security_group.application.id
  from_port                    = 8080
  to_port                      = 8080
  ip_protocol                  = "tcp"
}

# Retired: the ALB now reaches the services on 8443 only. Deleted in the next release with the HTTP
# target groups, as tasks the rollout has not yet replaced stay registered there (internal-alb).
resource "aws_vpc_security_group_ingress_rule" "load_balancer" {
  security_group_id            = aws_security_group.application.id
  referenced_security_group_id = module.internal_alb.security_group_id
  from_port                    = 8080
  to_port                      = 8080
  ip_protocol                  = "tcp"
}

# HTTPS from the ALB only; Cloud Map callers stay on 8080, so there is no 8443 rule from the group itself.
resource "aws_vpc_security_group_ingress_rule" "load_balancer_tls" {
  security_group_id            = aws_security_group.application.id
  referenced_security_group_id = module.internal_alb.security_group_id
  from_port                    = 8443
  to_port                      = 8443
  ip_protocol                  = "tcp"
}

data "aws_iam_policy_document" "tasks" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["ecs-tasks.amazonaws.com"]
    }

    condition {
      test     = "StringEquals"
      variable = "aws:SourceAccount"
      values   = [data.aws_caller_identity.current.account_id]
    }

  }

}

resource "aws_iam_role" "execution" {
  name               = "${local.name}-execution"
  assume_role_policy = data.aws_iam_policy_document.tasks.json
}

resource "aws_iam_role_policy_attachment" "execution" {
  role       = aws_iam_role.execution.name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AmazonECSTaskExecutionRolePolicy"
}

resource "aws_iam_role_policy" "execution" {
  role = aws_iam_role.execution.id
  policy = jsonencode({
    Version = "2012-10-17", Statement = [{
      Effect = "Allow", Action = ["secretsmanager:GetSecretValue"], Resource = concat([module.aurora.master_secret_arn], [for secret in aws_secretsmanager_secret.database : secret.arn], [for secret in aws_secretsmanager_secret.runtime : secret.arn], [for secret in data.aws_secretsmanager_secret.operator : secret.arn])
      }
    ]
    }
  )
}
