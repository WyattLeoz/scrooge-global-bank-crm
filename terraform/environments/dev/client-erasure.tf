# GDPR erasure (Art. 17). An Admin erases a client in Client Management, which blanks the client, keeps a
# soft-deleted tombstone and publishes client.erased on the CRM bus (detail: the client and legal entity IDs, never
# personal data). This rule fans it out to one queue per service that holds its own copies: the case service blanks its
# client copies, emails and quotes and deletes the attached files; Engagement & Outreach deletes its notes. The lake
# export leaves soft-deleted clients out, so it needs no queue. Each consumer is idempotent, so a redelivery is
# harmless; one that fails 5 times waits in its dead-letter queue and raises an alarm, because an erasure must not be
# dropped.

locals {
  client_erasure_consumers = {
    cases    = "client-request-case-management"
    outreach = "engagement-outreach"
  }
}

resource "aws_cloudwatch_event_rule" "client_erased" {
  name           = "${local.name}-client-erased"
  description    = "Routes client erasures from Client Management to every service that keeps a copy of client data"
  event_bus_name = aws_cloudwatch_event_bus.main.name
  event_pattern = jsonencode({
    source      = ["crm.client-management"]
    detail-type = ["client.erased"]
  })
}

module "client_erasure_queue" {
  source                = "../../modules/sqs"
  for_each              = local.client_erasure_consumers
  name                  = "${local.name}-client-erasure-${each.key}"
  eventbridge_rule_arns = [aws_cloudwatch_event_rule.client_erased.arn]
  source_account_id     = data.aws_caller_identity.current.account_id
  # One client's copies, and for cases its files, with plenty to spare.
  visibility_timeout_seconds = 300
}

# Where EventBridge puts an erasure it could not deliver to a queue at all.
resource "aws_sqs_queue" "client_erasure_routing_dead_letter" {
  name                      = "${local.name}-client-erasure-routing-dlq"
  message_retention_seconds = 1209600
  receive_wait_time_seconds = 20
  sqs_managed_sse_enabled   = true
}

data "aws_iam_policy_document" "client_erasure_routing_dead_letter" {
  statement {
    sid       = "DenyInsecureTransport"
    effect    = "Deny"
    actions   = ["sqs:*"]
    resources = [aws_sqs_queue.client_erasure_routing_dead_letter.arn]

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
    resources = [aws_sqs_queue.client_erasure_routing_dead_letter.arn]

    principals {
      type        = "Service"
      identifiers = ["events.amazonaws.com"]
    }

    condition {
      test     = "ArnEquals"
      variable = "aws:SourceArn"
      values   = [aws_cloudwatch_event_rule.client_erased.arn]
    }

    condition {
      test     = "StringEquals"
      variable = "aws:SourceAccount"
      values   = [data.aws_caller_identity.current.account_id]
    }
  }
}

resource "aws_sqs_queue_policy" "client_erasure_routing_dead_letter" {
  queue_url = aws_sqs_queue.client_erasure_routing_dead_letter.url
  policy    = data.aws_iam_policy_document.client_erasure_routing_dead_letter.json
}

resource "aws_cloudwatch_event_target" "client_erased" {
  for_each       = local.client_erasure_consumers
  rule           = aws_cloudwatch_event_rule.client_erased.name
  event_bus_name = aws_cloudwatch_event_bus.main.name
  target_id      = "client-erasure-${each.key}"
  arn            = module.client_erasure_queue[each.key].queue.arn

  retry_policy {
    maximum_event_age_in_seconds = 86400
    maximum_retry_attempts       = 185
  }

  dead_letter_config {
    arn = aws_sqs_queue.client_erasure_routing_dead_letter.arn
  }

  depends_on = [aws_sqs_queue_policy.client_erasure_routing_dead_letter, module.client_erasure_queue]
}

resource "aws_iam_role_policy" "client_erasure_consumer" {
  for_each = local.client_erasure_consumers
  name     = "${local.name}-client-erasure-${each.key}"
  # The service's task role (modules/ecs-service names it after the service).
  role = reverse(split("/", module.service[each.value].task_role_arn))[0]
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect   = "Allow"
      Action   = ["sqs:ReceiveMessage", "sqs:DeleteMessage", "sqs:ChangeMessageVisibility", "sqs:GetQueueAttributes"]
      Resource = [module.client_erasure_queue[each.key].queue.arn]
    }]
  })
}

# The case service deletes the client's case attachments. The documents bucket is versioned, so a file is gone only when
# every version and delete marker is.
resource "aws_iam_role_policy" "client_erasure_case_files" {
  name = "${local.name}-client-erasure-case-files"
  role = reverse(split("/", module.service["client-request-case-management"].task_role_arn))[0]
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Effect   = "Allow"
        Action   = ["s3:ListBucketVersions"]
        Resource = [aws_s3_bucket.documents.arn]
        Condition = {
          StringLike = { "s3:prefix" = ["${local.document_read_prefix}*"] }
        }
      },
      {
        Effect   = "Allow"
        Action   = ["s3:DeleteObject", "s3:DeleteObjectVersion"]
        Resource = ["${aws_s3_bucket.documents.arn}/${local.document_read_prefix}*"]
      },
    ]
  })
}

# Client Management deletes the client's onboarding documents (every version) before the erasure commits.
resource "aws_iam_role_policy" "client_erasure_onboarding_files" {
  name = "${local.name}-client-erasure-onboarding-files"
  role = reverse(split("/", module.service["client-management"].task_role_arn))[0]
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Effect   = "Allow"
        Action   = ["s3:ListBucketVersions"]
        Resource = [aws_s3_bucket.documents.arn]
        Condition = {
          StringLike = { "s3:prefix" = ["onboarding/*"] }
        }
      },
      {
        Effect   = "Allow"
        Action   = ["s3:DeleteObject", "s3:DeleteObjectVersion"]
        Resource = ["${aws_s3_bucket.documents.arn}/onboarding/*"]
      },
    ]
  })
}

# An erasure a service failed 5 times, or one EventBridge could not deliver: that client's data is still there.
resource "aws_cloudwatch_metric_alarm" "client_erasure_dead_letter" {
  for_each = merge(
    { for key, _ in local.client_erasure_consumers : key => module.client_erasure_queue[key].dead_letter.name },
    { routing = aws_sqs_queue.client_erasure_routing_dead_letter.name },
  )
  alarm_name          = "${local.name}-client-erasure-${each.key}-dead-letter"
  alarm_description   = "A client erasure did not finish (${each.key}); see that service's logs, fix the cause, then redrive. The client's data is not yet erased there."
  comparison_operator = "GreaterThanThreshold"
  evaluation_periods  = 1
  metric_name         = "ApproximateNumberOfMessagesVisible"
  namespace           = "AWS/SQS"
  period              = 60
  statistic           = "Maximum"
  threshold           = 0
  treat_missing_data  = "notBreaching"
  dimensions = {
    QueueName = each.value
  }

  alarm_actions = [aws_sns_topic.alarms.arn]
}
