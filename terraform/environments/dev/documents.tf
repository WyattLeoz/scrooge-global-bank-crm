# Documents clients send (bills, statements, identity documents) and the Lambda that reads them.
#
# A service stores a file under its prefix (client requests: cases/<case>/<attachment>). S3 queues a read request, the
# document reader (lambdas/document-reader) reads the file with Bedrock and queues the result for the service.
# Only the case service and the reader can read the files, and only through their roles.

locals {
  documents_bucket     = "${local.name}-${data.aws_caller_identity.current.account_id}-documents"
  document_model_id    = "apac.amazon.nova-pro-v1:0"
  document_read_prefix = "cases/"
}

resource "aws_s3_bucket" "documents" {
  bucket        = local.documents_bucket
  force_destroy = true
}

resource "aws_s3_bucket_public_access_block" "documents" {
  bucket                  = aws_s3_bucket.documents.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_ownership_controls" "documents" {
  bucket = aws_s3_bucket.documents.id
  rule {
    object_ownership = "BucketOwnerEnforced"
  }

}

resource "aws_s3_bucket_versioning" "documents" {
  bucket = aws_s3_bucket.documents.id
  versioning_configuration {
    status = "Enabled"
  }

}

resource "aws_s3_bucket_server_side_encryption_configuration" "documents" {
  bucket = aws_s3_bucket.documents.id
  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm     = "aws:kms"
      kms_master_key_id = aws_kms_key.main.arn
    }

    bucket_key_enabled = true
  }

}

# Documents are kept for var.document_retention_days, then deleted; a bank would keep them for years.
resource "aws_s3_bucket_lifecycle_configuration" "documents" {
  bucket = aws_s3_bucket.documents.id
  rule {
    id     = "retention"
    status = "Enabled"
    filter {}
    expiration {
      days = var.document_retention_days
    }

    noncurrent_version_expiration {
      noncurrent_days = 1
    }

    abort_incomplete_multipart_upload {
      days_after_initiation = 1
    }

  }

  depends_on = [aws_s3_bucket_versioning.documents]
}

data "aws_iam_policy_document" "documents" {
  statement {
    sid       = "HttpsOnly"
    effect    = "Deny"
    actions   = ["s3:*"]
    resources = [aws_s3_bucket.documents.arn, "${aws_s3_bucket.documents.arn}/*"]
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

resource "aws_s3_bucket_policy" "documents" {
  bucket     = aws_s3_bucket.documents.id
  policy     = data.aws_iam_policy_document.documents.json
  depends_on = [aws_s3_bucket_public_access_block.documents]
}

# document-reads: files to read. document-readings & client-onboarding-readings: what was read. Each has a dead-letter queue.
module "document_queue" {
  source             = "../../modules/sqs"
  for_each           = toset(["document-reads", "document-readings", "client-onboarding-readings"])
  name               = "${local.name}-${each.key}"
  manage_main_policy = each.key != "document-reads"
  # Onboarding readings carry the NRIC/FIN read from an identity card, so they use the main key.
  kms_key_arn = each.key == "client-onboarding-readings" ? aws_kms_key.main.arn : null
}

data "aws_iam_policy_document" "document_reads" {
  statement {
    actions   = ["sqs:SendMessage"]
    resources = [module.document_queue["document-reads"].queue.arn]
    principals {
      type        = "Service"
      identifiers = ["s3.amazonaws.com"]
    }

    condition {
      test     = "ArnEquals"
      variable = "aws:SourceArn"
      values   = [aws_s3_bucket.documents.arn]
    }

    condition {
      test     = "StringEquals"
      variable = "aws:SourceAccount"
      values   = [data.aws_caller_identity.current.account_id]
    }

  }

}

resource "aws_sqs_queue_policy" "document_reads" {
  queue_url = module.document_queue["document-reads"].queue.url
  policy    = data.aws_iam_policy_document.document_reads.json
}

# AWS Backup needs EventBridge delivery on any S3 bucket it backs up, and turns it on itself at each
# backup job. Declaring it here stops every dev apply from switching it off again.
resource "aws_s3_bucket_notification" "documents" {
  bucket      = aws_s3_bucket.documents.id
  eventbridge = true
  queue {
    queue_arn     = module.document_queue["document-reads"].queue.arn
    events        = ["s3:ObjectCreated:*"]
    filter_prefix = local.document_read_prefix
  }

  depends_on = [aws_sqs_queue_policy.document_reads]
}

# The reader Lambda.

data "archive_file" "document_reader" {
  type       = "zip"
  source_dir = "${path.module}/../../../lambdas/document-reader"
  # Python's caches are left out, so the zip (and its hash) is the same on every machine.
  excludes    = ["tests", "evals", "README.md", ".gitignore", "**/__pycache__/**", "**/*.pyc"]
  output_path = "${path.module}/.build/document-reader.zip"
}

data "aws_iam_policy_document" "lambda_trust" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["lambda.amazonaws.com"]
    }

  }

}

resource "aws_iam_role" "document_reader" {
  name               = "${local.name}-document-reader"
  assume_role_policy = data.aws_iam_policy_document.lambda_trust.json
}

resource "aws_iam_role_policy_attachment" "document_reader_logs" {
  role       = aws_iam_role.document_reader.name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AWSLambdaBasicExecutionRole"
}

resource "aws_iam_role_policy" "document_reader" {
  role = aws_iam_role.document_reader.id
  policy = jsonencode({
    Version = "2012-10-17", Statement = [
      { Effect = "Allow", Action = ["s3:GetObject"], Resource = ["${aws_s3_bucket.documents.arn}/*"] },
      # Without it S3 answers 403, not 404, for a file that is no longer stored, so it could not be told apart.
      { Effect = "Allow", Action = ["s3:ListBucket"], Resource = [aws_s3_bucket.documents.arn] },
      # Decrypt: documents and the onboarding readings queue. GenerateDataKey: sending to that queue.
      { Effect = "Allow", Action = ["kms:Decrypt", "kms:GenerateDataKey"], Resource = [aws_kms_key.main.arn] },
      {
        Effect   = "Allow", Action = ["sqs:ReceiveMessage", "sqs:DeleteMessage", "sqs:ChangeMessageVisibility", "sqs:GetQueueAttributes"],
        Resource = [module.document_queue["document-reads"].queue.arn]
      },
      { Effect = "Allow", Action = ["sqs:SendMessage"], Resource = [module.document_queue["document-readings"].queue.arn, module.document_queue["client-onboarding-readings"].queue.arn] },
      {
        Effect = "Allow", Action = ["bedrock:InvokeModel"],
        # The APAC profile routes to the model in any of its regions.
        Resource = ["arn:aws:bedrock:*::foundation-model/${trimprefix(local.document_model_id, "apac.")}",
        "arn:aws:bedrock:${var.aws_region}:${data.aws_caller_identity.current.account_id}:inference-profile/${local.document_model_id}"]
      }
    ]
  })
}

resource "aws_cloudwatch_log_group" "document_reader" {
  name              = "/aws/lambda/${local.name}-document-reader"
  retention_in_days = 14
}

resource "aws_lambda_function" "document_reader" {
  function_name    = "${local.name}-document-reader"
  role             = aws_iam_role.document_reader.arn
  runtime          = "python3.13"
  handler          = "reader.handler.handler"
  filename         = data.archive_file.document_reader.output_path
  source_code_hash = data.archive_file.document_reader.output_base64sha256
  # Up to two model calls of two 60 s attempts each; under the read queue's 300 s visibility timeout.
  timeout     = 270
  memory_size = 512
  environment {
    variables = {
      MODEL_ID                      = local.document_model_id
      READINGS_QUEUE_URL            = module.document_queue["document-readings"].queue.url
      ONBOARDING_READINGS_QUEUE_URL = module.document_queue["client-onboarding-readings"].queue.url
    }
  }

  depends_on = [aws_iam_role_policy_attachment.document_reader_logs, aws_cloudwatch_log_group.document_reader]
}

# A few at a time keeps Bedrock calls inside quota while a big Fetch clears in minutes; a failed file is tried again,
# then dead-lettered.
resource "aws_lambda_event_source_mapping" "document_reader" {
  event_source_arn        = module.document_queue["document-reads"].queue.arn
  function_name           = aws_lambda_function.document_reader.arn
  batch_size              = 1
  function_response_types = ["ReportBatchItemFailures"]
  scaling_config {
    maximum_concurrency = 5
  }

  depends_on = [aws_iam_role_policy.document_reader]
}
