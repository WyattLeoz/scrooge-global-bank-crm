resource "aws_cloudwatch_event_bus" "main" {
  name = "${local.name}-events"
}

resource "aws_cloudwatch_event_rule" "audit" {
  name           = "${local.name}-audit"
  description    = "Routes canonical CRM audit events to durable ingestion"
  event_bus_name = aws_cloudwatch_event_bus.main.name
  event_pattern = jsonencode({
    source = [
      "crm.user-management",
      "crm.client-management",
      "crm.client-request-case-management",
      "crm.engagement-outreach",
      "crm.lake-exporter",
    ]
    detail-type = ["CRM Audit Event"]
  })
}

resource "aws_sqs_queue" "audit_routing_dead_letter" {
  name                      = "${local.name}-audit-routing-dlq"
  message_retention_seconds = 1209600
  receive_wait_time_seconds = 20
  kms_master_key_id         = aws_kms_key.main.arn
}

data "aws_iam_policy_document" "audit_routing_dead_letter" {
  statement {
    sid       = "DenyInsecureTransport"
    effect    = "Deny"
    actions   = ["sqs:*"]
    resources = [aws_sqs_queue.audit_routing_dead_letter.arn]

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

  statement {
    sid       = "AllowEventBridgeRoutingFailures"
    actions   = ["sqs:SendMessage"]
    resources = [aws_sqs_queue.audit_routing_dead_letter.arn]

    principals {
      type        = "Service"
      identifiers = ["events.amazonaws.com"]
    }

    condition {
      test     = "ArnEquals"
      variable = "aws:SourceArn"
      values   = [aws_cloudwatch_event_rule.audit.arn]
    }

    condition {
      test     = "StringEquals"
      variable = "aws:SourceAccount"
      values   = [data.aws_caller_identity.current.account_id]
    }
  }
}

resource "aws_sqs_queue_policy" "audit_routing_dead_letter" {
  queue_url = aws_sqs_queue.audit_routing_dead_letter.url
  policy    = data.aws_iam_policy_document.audit_routing_dead_letter.json
}

resource "aws_cloudwatch_event_target" "audit" {
  rule           = aws_cloudwatch_event_rule.audit.name
  event_bus_name = aws_cloudwatch_event_bus.main.name
  target_id      = "audit-ingestion"
  arn            = module.queue["audit"].queue.arn

  dead_letter_config {
    arn = aws_sqs_queue.audit_routing_dead_letter.arn
  }

  depends_on = [
    aws_sqs_queue_policy.audit_routing_dead_letter,
    module.queue,
  ]
}

data "archive_file" "audit_ingestion" {
  type        = "zip"
  source_dir  = "${path.module}/../../../lambdas/audit-ingestion"
  excludes    = ["tests", "README.md", "**/__pycache__/**", "**/*.pyc"]
  output_path = "${path.module}/.build/audit-ingestion.zip"
}

resource "aws_iam_role" "audit_ingestion" {
  name               = "${local.name}-audit-ingestion"
  assume_role_policy = data.aws_iam_policy_document.lambda_trust.json
}

resource "aws_iam_role_policy_attachment" "audit_ingestion_logs" {
  role       = aws_iam_role.audit_ingestion.name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AWSLambdaBasicExecutionRole"
}

resource "aws_iam_role_policy" "audit_ingestion" {
  role = aws_iam_role.audit_ingestion.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Effect = "Allow"
        Action = [
          "sqs:ReceiveMessage",
          "sqs:DeleteMessage",
          "sqs:ChangeMessageVisibility",
          "sqs:GetQueueAttributes",
        ]
        Resource = [module.queue["audit"].queue.arn]
      },
      {
        Effect   = "Allow"
        Action   = ["dynamodb:GetItem", "dynamodb:PutItem"]
        Resource = [aws_dynamodb_table.audit.arn]
      },
      {
        Effect   = "Allow"
        Action   = ["kms:Decrypt"]
        Resource = [aws_kms_key.main.arn]
      },
    ]
  })
}

resource "aws_cloudwatch_log_group" "audit_ingestion" {
  name              = "/aws/lambda/${local.name}-audit-ingestion"
  retention_in_days = 30
  kms_key_id        = aws_kms_key.main.arn
}

resource "aws_lambda_function" "audit_ingestion" {
  function_name    = "${local.name}-audit-ingestion"
  role             = aws_iam_role.audit_ingestion.arn
  runtime          = "python3.13"
  handler          = "audit_ingestion.handler.handler"
  filename         = data.archive_file.audit_ingestion.output_path
  source_code_hash = data.archive_file.audit_ingestion.output_base64sha256
  timeout          = 30
  memory_size      = 256

  environment {
    variables = {
      AUDIT_TABLE_NAME = aws_dynamodb_table.audit.name
    }
  }

  depends_on = [
    aws_iam_role_policy.audit_ingestion,
    aws_iam_role_policy_attachment.audit_ingestion_logs,
    aws_cloudwatch_log_group.audit_ingestion,
  ]
}

resource "aws_lambda_event_source_mapping" "audit_ingestion" {
  event_source_arn                   = module.queue["audit"].queue.arn
  function_name                      = aws_lambda_function.audit_ingestion.arn
  batch_size                         = 100
  maximum_batching_window_in_seconds = 240
  function_response_types            = ["ReportBatchItemFailures"]

  scaling_config {
    maximum_concurrency = 5
  }
}

resource "aws_sns_topic" "alarms" {
  name = "${local.name}-alarms"
}
