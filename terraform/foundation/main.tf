data "aws_caller_identity" "current" {}

resource "aws_ecr_repository" "service" {
  for_each = var.repository_names

  name                 = "${var.project_name}/${each.value}"
  image_tag_mutability = "IMMUTABLE"
  force_delete         = false

  encryption_configuration {
    encryption_type = "AES256"
  }

  image_scanning_configuration {
    scan_on_push = true
  }
}

resource "aws_ecr_lifecycle_policy" "service" {
  for_each = aws_ecr_repository.service

  repository = each.value.name
  policy = jsonencode({
    rules = [{
      rulePriority = 1
      description  = "Keep the newest ${var.image_retention_count} images"
      selection = {
        tagStatus   = "any"
        countType   = "imageCountMoreThan"
        countNumber = var.image_retention_count
      }
      action = { type = "expire" }
    }]
  })
}

resource "aws_s3_bucket" "frontend_artifacts" {
  bucket        = "${var.project_name}-${data.aws_caller_identity.current.account_id}-frontend-artifacts"
  force_destroy = false
}

resource "aws_s3_bucket_ownership_controls" "frontend_artifacts" {
  bucket = aws_s3_bucket.frontend_artifacts.id

  rule {
    object_ownership = "BucketOwnerEnforced"
  }
}

resource "aws_s3_bucket_public_access_block" "frontend_artifacts" {
  bucket = aws_s3_bucket.frontend_artifacts.id

  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_server_side_encryption_configuration" "frontend_artifacts" {
  bucket = aws_s3_bucket.frontend_artifacts.id

  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm = "AES256"
    }
  }
}

resource "aws_s3_bucket_versioning" "frontend_artifacts" {
  bucket = aws_s3_bucket.frontend_artifacts.id

  versioning_configuration {
    status = "Enabled"
  }
}

resource "aws_s3_bucket_lifecycle_configuration" "frontend_artifacts" {
  bucket = aws_s3_bucket.frontend_artifacts.id

  rule {
    id     = "expire-builds"
    status = "Enabled"

    filter {
      prefix = "builds/"
    }

    expiration {
      days = var.frontend_build_retention_days
    }

    noncurrent_version_expiration {
      noncurrent_days = 7
    }
  }

  depends_on = [aws_s3_bucket_versioning.frontend_artifacts]
}

data "aws_iam_policy_document" "frontend_artifacts" {
  statement {
    sid     = "DenyInsecureTransport"
    effect  = "Deny"
    actions = ["s3:*"]
    resources = [
      aws_s3_bucket.frontend_artifacts.arn,
      "${aws_s3_bucket.frontend_artifacts.arn}/*",
    ]

    principals {
      type        = "*"
      identifiers = ["*"]
    }

    condition {
      test     = "Bool"
      variable = "aws:SecureTransport"
      values   = ["false"]
    }
  }
}

resource "aws_s3_bucket_policy" "frontend_artifacts" {
  bucket = aws_s3_bucket.frontend_artifacts.id
  policy = data.aws_iam_policy_document.frontend_artifacts.json
}
