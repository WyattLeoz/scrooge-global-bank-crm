data "aws_caller_identity" "current" {
}

resource "aws_guardduty_detector" "main" {
  enable = true
}

resource "aws_s3_bucket" "trail" {
  bucket        = "scrooge-crm-${data.aws_caller_identity.current.account_id}-cloudtrail"
  force_destroy = false
  lifecycle {
    prevent_destroy = true
  }

}

resource "aws_s3_bucket_public_access_block" "trail" {
  bucket                  = aws_s3_bucket.trail.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_versioning" "trail" {
  bucket = aws_s3_bucket.trail.id
  versioning_configuration {
    status = "Enabled"
  }

}

# Log files are write-once: each version is locked for 30 days in governance mode. S3 allows Object Lock on an
# existing bucket once versioning is on, but never lets it be turned off again. Only the account root user may
# bypass or change the retention; see the bucket policy below.
resource "aws_s3_bucket_object_lock_configuration" "trail" {
  bucket              = aws_s3_bucket.trail.id
  object_lock_enabled = "Enabled"
  rule {
    default_retention {
      mode = "GOVERNANCE"
      days = 30
    }
  }

  depends_on = [aws_s3_bucket_versioning.trail]
}

resource "aws_s3_bucket_server_side_encryption_configuration" "trail" {
  bucket = aws_s3_bucket.trail.id
  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm = "AES256"
    }
  }

}

resource "aws_s3_bucket_policy" "trail" {
  bucket = aws_s3_bucket.trail.id
  policy = jsonencode({
    Version = "2012-10-17", Statement = [
      {
        Effect = "Allow", Principal = {
          Service = "cloudtrail.amazonaws.com"
        },
        Action = "s3:GetBucketAcl", Resource = aws_s3_bucket.trail.arn, Condition = {
          StringEquals = {
            "aws:SourceArn" = "arn:aws:cloudtrail:ap-southeast-1:${data.aws_caller_identity.current.account_id}:trail/scrooge-crm"
          }
        }
      },

      {
        Effect = "Allow", Principal = {
          Service = "cloudtrail.amazonaws.com"
        },
        Action = "s3:PutObject", Resource = "${aws_s3_bucket.trail.arn}/AWSLogs/${data.aws_caller_identity.current.account_id}/*", Condition = {
          StringEquals = {
            "aws:SourceArn" = "arn:aws:cloudtrail:ap-southeast-1:${data.aws_caller_identity.current.account_id}:trail/scrooge-crm", "s3:x-amz-acl" = "bucket-owner-full-control"
          }
        }
      },

      {
        Sid      = "OnlyRootChangesRetention", Effect = "Deny", Principal = "*",
        Action   = ["s3:BypassGovernanceRetention", "s3:PutObjectRetention", "s3:PutBucketObjectLockConfiguration"],
        Resource = [aws_s3_bucket.trail.arn, "${aws_s3_bucket.trail.arn}/*"],
        Condition = {
          ArnNotEquals = {
            "aws:PrincipalArn" = "arn:aws:iam::${data.aws_caller_identity.current.account_id}:root"
          }
        }
      }

    ]
    }
  )
  # The deny also stops Terraform changing the lock, so the lock is set first.
  depends_on = [aws_s3_bucket_object_lock_configuration.trail]
}

resource "aws_cloudtrail" "main" {
  name                          = "scrooge-crm"
  s3_bucket_name                = aws_s3_bucket.trail.id
  is_multi_region_trail         = true
  include_global_service_events = true
  enable_log_file_validation    = true
  depends_on                    = [aws_s3_bucket_policy.trail]
  lifecycle {
    prevent_destroy = true
  }

}

