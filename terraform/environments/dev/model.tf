data "aws_ecr_repository" "model" {
  count = var.enable_model_endpoint ? 1 : 0
  name  = "${var.project_name}/document-model"
}

data "aws_s3_bucket" "artifacts" {
  count  = var.enable_model_endpoint ? 1 : 0
  bucket = "${var.project_name}-${data.aws_caller_identity.current.account_id}-frontend-artifacts"
}

resource "aws_iam_role" "model" {
  count = var.enable_model_endpoint ? 1 : 0
  name  = "${local.name}-document-model"
  assume_role_policy = jsonencode({
    Version = "2012-10-17", Statement = [{
      Effect = "Allow", Action = "sts:AssumeRole", Principal = {
        Service = "sagemaker.amazonaws.com"
      },
      Condition = {
        StringEquals = {
          "aws:SourceAccount" = data.aws_caller_identity.current.account_id
        }
      }
      }
    ]
    }
  )
}

resource "aws_iam_role_policy" "model" {
  count = var.enable_model_endpoint ? 1 : 0
  role  = aws_iam_role.model[0].id
  policy = jsonencode({
    Version = "2012-10-17", Statement = [
      {
        Effect = "Allow", Action = ["s3:GetObject"], Resource = ["${data.aws_s3_bucket.artifacts[0].arn}/models/*"]
      },

      {
        Effect = "Allow", Action = ["s3:ListBucket"], Resource = [data.aws_s3_bucket.artifacts[0].arn]
      },

      {
        Effect = "Allow", Action = ["ecr:GetAuthorizationToken"], Resource = ["*"]
      },

      {
        Effect = "Allow", Action = ["ecr:BatchGetImage", "ecr:GetDownloadUrlForLayer", "ecr:BatchCheckLayerAvailability"], Resource = [data.aws_ecr_repository.model[0].arn]
      },

      {
        Effect = "Allow", Action = ["logs:CreateLogGroup", "logs:CreateLogStream", "logs:PutLogEvents"], Resource = ["arn:aws:logs:${var.aws_region}:${data.aws_caller_identity.current.account_id}:log-group:/aws/sagemaker/*"]
      }

    ]
    }
  )
}

resource "aws_sagemaker_model" "main" {
  count                    = var.enable_model_endpoint ? 1 : 0
  name                     = "${local.name}-model-${substr(sha256("${var.model_image_digest}:${var.model_artifact_key}"), 0, 12)}"
  execution_role_arn       = aws_iam_role.model[0].arn
  enable_network_isolation = true
  primary_container {
    image          = "${data.aws_ecr_repository.model[0].repository_url}@${var.model_image_digest}"
    model_data_url = "s3://${data.aws_s3_bucket.artifacts[0].id}/${var.model_artifact_key}"
    environment = {
      DEVICE = "cuda"
    }

  }

  lifecycle {
    create_before_destroy = true
    precondition {
      condition     = can(regex("^sha256:[a-f0-9]{64}$", var.model_image_digest)) && startswith(var.model_artifact_key, "models/")
      error_message = "Enabling GPU inference requires a verified image digest and models/ artifact key."
    }

  }

  depends_on = [aws_iam_role_policy.model]
}

resource "aws_sagemaker_endpoint_configuration" "main" {
  count       = var.enable_model_endpoint ? 1 : 0
  name_prefix = "${local.name}-document-model-"
  production_variants {
    variant_name           = "primary"
    model_name             = aws_sagemaker_model.main[0].name
    initial_instance_count = 1
    instance_type          = "ml.g5.xlarge"
    inference_ami_version  = "al2023-ami-sagemaker-inference-gpu-4-1"
  }

  lifecycle {
    create_before_destroy = true
  }

}

resource "aws_sagemaker_endpoint" "main" {
  count                = var.enable_model_endpoint ? 1 : 0
  name                 = "${local.name}-document-model"
  endpoint_config_name = aws_sagemaker_endpoint_configuration.main[0].name
}
