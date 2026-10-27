locals {
  # The provider conflicts on argument presence: false is still configured.
  # Omit SQS-managed encryption entirely when a customer-managed key is set.
  queue_encryption = {
    kms_master_key_id       = var.kms_key_arn
    sqs_managed_sse_enabled = var.kms_key_arn == null ? true : null
  }
}

resource "aws_sqs_queue" "dead_letter" {
  name                      = "${var.name}-dlq"
  message_retention_seconds = 1209600
  kms_master_key_id         = local.queue_encryption.kms_master_key_id
  sqs_managed_sse_enabled   = local.queue_encryption.sqs_managed_sse_enabled
}

resource "aws_sqs_queue" "main" {
  name                       = var.name
  message_retention_seconds  = 1209600
  receive_wait_time_seconds  = 20
  visibility_timeout_seconds = var.visibility_timeout_seconds
  kms_master_key_id          = local.queue_encryption.kms_master_key_id
  sqs_managed_sse_enabled    = local.queue_encryption.sqs_managed_sse_enabled
  redrive_policy = jsonencode({
    deadLetterTargetArn = aws_sqs_queue.dead_letter.arn, maxReceiveCount = 5
    }
  )
}

resource "aws_sqs_queue_redrive_allow_policy" "main" {
  queue_url = aws_sqs_queue.dead_letter.url
  redrive_allow_policy = jsonencode({
    redrivePermission = "byQueue", sourceQueueArns = [aws_sqs_queue.main.arn]
    }
  )
}

data "aws_iam_policy_document" "transport" {
  for_each = {
    main        = aws_sqs_queue.main.arn
    dead_letter = aws_sqs_queue.dead_letter.arn
  }

  statement {
    sid       = "DenyInsecureTransport"
    effect    = "Deny"
    actions   = ["sqs:*"]
    resources = [each.value]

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

  dynamic "statement" {
    for_each = each.key == "main" && length(var.eventbridge_rule_arns) > 0 ? [true] : []
    content {
      sid       = "AllowEventBridge"
      actions   = ["sqs:SendMessage"]
      resources = [aws_sqs_queue.main.arn]

      principals {
        type        = "Service"
        identifiers = ["events.amazonaws.com"]
      }

      condition {
        test     = "ArnEquals"
        variable = "aws:SourceArn"
        values   = sort(var.eventbridge_rule_arns)
      }

      condition {
        test     = "StringEquals"
        variable = "aws:SourceAccount"
        values   = [var.source_account_id]
      }
    }
  }
}

resource "aws_sqs_queue_policy" "main" {
  count     = var.manage_main_policy ? 1 : 0
  queue_url = aws_sqs_queue.main.url
  policy    = data.aws_iam_policy_document.transport["main"].json
}

resource "aws_sqs_queue_policy" "dead_letter" {
  queue_url = aws_sqs_queue.dead_letter.url
  policy    = data.aws_iam_policy_document.transport["dead_letter"].json
}
