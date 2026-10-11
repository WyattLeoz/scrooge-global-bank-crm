data "aws_iam_policy_document" "model_trust" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["sagemaker.amazonaws.com"]
    }
    condition {
      test     = "StringEquals"
      variable = "aws:SourceAccount"
      values   = [data.aws_caller_identity.current.account_id]
    }
  }
}
resource "aws_iam_role" "model" {
  name               = "${local.name}-model"
  assume_role_policy = data.aws_iam_policy_document.model_trust.json
}
data "aws_iam_policy_document" "model" {
  statement {
    actions   = ["s3:ListBucket"]
    resources = [aws_s3_bucket.private["model-artifacts"].arn]
  }
  statement {
    actions   = ["s3:GetObject"]
    resources = ["${aws_s3_bucket.private["model-artifacts"].arn}/models/*"]
  }
  statement {
    actions   = ["ecr:GetAuthorizationToken"]
    resources = ["*"]
  }
  statement {
    actions   = ["ecr:BatchGetImage", "ecr:GetDownloadUrlForLayer", "ecr:BatchCheckLayerAvailability"]
    resources = [aws_ecr_repository.model.arn]
  }
  statement {
    actions   = ["logs:CreateLogStream", "logs:PutLogEvents", "logs:DescribeLogStreams"]
    resources = ["${aws_cloudwatch_log_group.model.arn}:*"]
  }
}
resource "aws_iam_role_policy" "model" {
  name   = "model-runtime"
  role   = aws_iam_role.model.id
  policy = data.aws_iam_policy_document.model.json
}
resource "aws_cloudwatch_log_group" "model" {
  name              = "/aws/sagemaker/Endpoints/${local.name}"
  retention_in_days = 7
}
resource "aws_sagemaker_model" "tester" {
  count                    = var.enable_model_endpoint ? 1 : 0
  execution_role_arn       = aws_iam_role.model.arn
  enable_network_isolation = true
  primary_container {
    image          = "${aws_ecr_repository.model.repository_url}@${var.model_image_digest}"
    model_data_url = "s3://${aws_s3_bucket.private["model-artifacts"].id}/${var.model_artifact_key}"
    environment    = { DEVICE = "cuda" }
  }
  lifecycle {
    precondition {
      condition     = var.model_image_digest != "" && var.model_artifact_key != ""
      error_message = "Publish and verify the immutable model image and artifact before enabling the endpoint."
    }
  }
  depends_on = [aws_iam_role_policy.model]
}
resource "aws_sagemaker_endpoint_configuration" "tester" {
  count       = var.enable_model_endpoint ? 1 : 0
  name_prefix = "${local.name}-"
  production_variants {
    variant_name           = "primary"
    model_name             = aws_sagemaker_model.tester[0].name
    initial_instance_count = 1
    instance_type          = var.model_instance_type
    inference_ami_version  = "al2023-ami-sagemaker-inference-gpu-4-1"
  }
  lifecycle {
    create_before_destroy = true
  }
}
resource "aws_sagemaker_endpoint" "tester" {
  count                = var.enable_model_endpoint ? 1 : 0
  name                 = local.name
  endpoint_config_name = aws_sagemaker_endpoint_configuration.tester[0].name
  depends_on           = [aws_cloudwatch_log_group.model]
}
