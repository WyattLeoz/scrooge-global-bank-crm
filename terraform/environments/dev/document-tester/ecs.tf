data "aws_iam_policy_document" "ecs_trust" {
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
    condition {
      test     = "ArnLike"
      variable = "aws:SourceArn"
      values   = ["arn:${data.aws_partition.current.partition}:ecs:${var.aws_region}:${data.aws_caller_identity.current.account_id}:*"]
    }
  }
}
resource "aws_iam_role" "execution" {
  name               = "${local.name}-execution"
  assume_role_policy = data.aws_iam_policy_document.ecs_trust.json
}
data "aws_iam_policy_document" "execution" {
  statement {
    actions   = ["ecr:GetAuthorizationToken"]
    resources = ["*"]
  }
  statement {
    actions   = ["ecr:BatchGetImage", "ecr:GetDownloadUrlForLayer", "ecr:BatchCheckLayerAvailability"]
    resources = [data.aws_ecr_repository.api.arn]
  }
  statement {
    actions   = ["logs:CreateLogStream", "logs:PutLogEvents"]
    resources = ["${aws_cloudwatch_log_group.api.arn}:*"]
  }
  statement {
    actions   = ["secretsmanager:GetSecretValue"]
    resources = [aws_secretsmanager_secret.tester.arn, aws_db_instance.tester.master_user_secret[0].secret_arn]
  }
}
resource "aws_iam_role_policy" "execution" {
  name   = "task-startup"
  role   = aws_iam_role.execution.id
  policy = data.aws_iam_policy_document.execution.json
}
resource "aws_iam_role" "application" {
  name               = "${local.name}-application"
  assume_role_policy = data.aws_iam_policy_document.ecs_trust.json
}
data "aws_iam_policy_document" "application" {
  statement {
    actions   = ["s3:PutObject", "s3:GetObject"]
    resources = ["${aws_s3_bucket.private["documents"].arn}/document-analyses/*"]
  }
  statement {
    actions   = ["textract:DetectDocumentText"]
    resources = ["*"]
  }
  statement {
    actions   = ["sagemaker:InvokeEndpoint"]
    resources = ["arn:${data.aws_partition.current.partition}:sagemaker:${var.aws_region}:${data.aws_caller_identity.current.account_id}:endpoint/${local.name}"]
  }
}
resource "aws_iam_role_policy" "application" {
  name   = "document-processing"
  role   = aws_iam_role.application.id
  policy = data.aws_iam_policy_document.application.json
}
resource "aws_cloudwatch_log_group" "api" {
  name              = "/ecs/${local.name}"
  retention_in_days = 7
}
resource "aws_ecs_cluster" "tester" {
  name = local.name
}
resource "aws_ecs_task_definition" "api" {
  count                    = var.enable_api ? 1 : 0
  family                   = local.name
  cpu                      = 512
  memory                   = 1024
  network_mode             = "awsvpc"
  requires_compatibilities = ["FARGATE"]
  execution_role_arn       = aws_iam_role.execution.arn
  task_role_arn            = aws_iam_role.application.arn
  runtime_platform {
    operating_system_family = "LINUX"
    cpu_architecture        = "X86_64"
  }
  container_definitions = jsonencode([{
    name         = "document-verification"
    image        = "${data.aws_ecr_repository.api.repository_url}@${var.api_image_digest}"
    essential    = true
    portMappings = [{ containerPort = 8080, protocol = "tcp" }]
    environment = [
      { name = "SPRING_PROFILES_ACTIVE", value = "tester" },
      { name = "DOCUMENT_TESTER_CLIENT_ID", value = "00000000-0000-0000-0000-000000000002" },
      { name = "DOCUMENT_TESTER_ACTOR_ID", value = "00000000-0000-0000-0000-000000000001" },
      { name = "AWS_REGION", value = var.aws_region },
      { name = "DOCUMENT_DB_URL", value = "jdbc:postgresql://${aws_db_instance.tester.address}:5432/document_verification?sslmode=require" },
      { name = "DOCUMENT_DB_USER", value = aws_db_instance.tester.username },
      { name = "DOCUMENT_BUCKET", value = aws_s3_bucket.private["documents"].id },
      { name = "DOCUMENT_MODEL_ENDPOINT", value = local.name },
      { name = "DOCUMENT_EXPECTED_MODEL_VERSION", value = var.model_version },
      { name = "DOCUMENT_EXPECTED_CHECKPOINT_SHA256", value = var.checkpoint_sha256 }
    ]
    secrets = [
      { name = "DOCUMENT_DB_PASSWORD", valueFrom = "${aws_db_instance.tester.master_user_secret[0].secret_arn}:password::" },
      { name = "DOCUMENT_TESTER_PASSWORD", valueFrom = aws_secretsmanager_secret.tester.arn }
    ]
    logConfiguration = {
      logDriver = "awslogs"
      options = {
        awslogs-group         = aws_cloudwatch_log_group.api.name
        awslogs-region        = var.aws_region
        awslogs-stream-prefix = "api"
      }
    }
  }])
  lifecycle {
    precondition {
      condition     = var.enable_model_endpoint && var.api_image_digest != "" && var.checkpoint_sha256 != ""
      error_message = "The API requires the real endpoint, immutable API image and converted checkpoint hash."
    }
  }
}
resource "aws_ecs_service" "api" {
  count                             = var.enable_api ? 1 : 0
  name                              = "document-verification"
  cluster                           = aws_ecs_cluster.tester.id
  task_definition                   = aws_ecs_task_definition.api[0].arn
  desired_count                     = 1
  launch_type                       = "FARGATE"
  platform_version                  = "1.4.0"
  wait_for_steady_state             = true
  health_check_grace_period_seconds = 120
  deployment_circuit_breaker {
    enable   = true
    rollback = true
  }
  network_configuration {
    subnets          = [for subnet in aws_subnet.application : subnet.id]
    security_groups  = [aws_security_group.application.id]
    assign_public_ip = false
  }
  load_balancer {
    target_group_arn = aws_lb_target_group.api.arn
    container_name   = "document-verification"
    container_port   = 8080
  }
  depends_on = [aws_lb_listener.api, aws_iam_role_policy.execution, aws_iam_role_policy.application,
  aws_sagemaker_endpoint.tester, aws_route.outbound]
}
