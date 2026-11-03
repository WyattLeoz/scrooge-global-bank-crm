# What happens when a schedule cannot start its task. EventBridge Scheduler retries a failed RunTask (no
# capacity, a throttle, an image that will not pull) twice within the max age below, then puts the failure on
# this queue. A retry only follows a RunTask that started nothing, and each job is safe to run again: the import
# claims files, the producer marks the windows it has sent, the export reads what changed since its last run, and the
# judge only reviews answers not reviewed yet. Each max age is shorter than the gap to the next run, so retries never overlap it.

locals {
  schedule_max_event_age = {
    transaction-import = 240
    bank-file-producer = 600
    lake-export        = 600
    lake-judge         = 3600
  }
  # The roles the schedules run as, for whichever jobs this environment has.
  schedule_roles = merge(
    { for key, role in aws_iam_role.transaction_import_schedule : "transaction-import" => role.id },
    { for key, role in aws_iam_role.bank_file_producer_schedule : "bank-file-producer" => role.id },
    { for key, role in aws_iam_role.lake_schedule : "lake" => role.id },
  )
}

# The message holds the schedule and target ARNs and the error, nothing from the task itself, so SQS's own
# encryption is enough and the schedules need no KMS permission.
resource "aws_sqs_queue" "schedule_dead_letter" {
  name                      = "${local.name}-schedule-dlq"
  message_retention_seconds = 1209600
  receive_wait_time_seconds = 20
  sqs_managed_sse_enabled   = true
}

resource "aws_sqs_queue_policy" "schedule_dead_letter" {
  queue_url = aws_sqs_queue.schedule_dead_letter.url
  policy = jsonencode({
    Version = "2012-10-17", Statement = [{
      Sid       = "DenyInsecureTransport", Effect = "Deny", Principal = "*", Action = "sqs:*"
      Resource  = aws_sqs_queue.schedule_dead_letter.arn
      Condition = { Bool = { "aws:SecureTransport" = "false" } }
    }]
  })
}

resource "aws_iam_role_policy" "schedule_dead_letter" {
  for_each = local.schedule_roles
  name     = "dead-letter"
  role     = each.value
  policy = jsonencode({
    Version = "2012-10-17", Statement = [{
      Effect = "Allow", Action = ["sqs:SendMessage"], Resource = [aws_sqs_queue.schedule_dead_letter.arn]
    }]
  })
}

resource "aws_cloudwatch_metric_alarm" "schedule_dead_letter" {
  alarm_name          = "${local.name}-schedule-dead-letter"
  alarm_description   = "A scheduled task could not be started after its retries; the message says which and why."
  comparison_operator = "GreaterThanThreshold"
  evaluation_periods  = 1
  metric_name         = "ApproximateNumberOfMessagesVisible"
  namespace           = "AWS/SQS"
  period              = 300
  statistic           = "Maximum"
  threshold           = 0
  treat_missing_data  = "notBreaching"
  dimensions = {
    QueueName = aws_sqs_queue.schedule_dead_letter.name
  }

  alarm_actions = [aws_sns_topic.alarms.arn]
}
