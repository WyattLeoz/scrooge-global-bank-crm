# Gmail intake for Case Desk: each new email an agent's mailbox sync finds becomes one message on case-intake, and a
# worker in the case service sorts it (one Bedrock call) and opens or updates the case. The sync runs when the agent
# presses Fetch and every 5 minutes; neither waits for the model. A message holds the agent and Gmail's message id,
# never the email. Only with Gmail switched on.

module "case_intake_queue" {
  source = "../../modules/sqs"
  count  = var.enable_case_gmail ? 1 : 0
  name   = "${local.name}-case-intake"
  # One email: a classification of up to two 20 s model calls, then its attachments sent for reading. A message not
  # done by then is delivered again, and after 5 deliveries it goes to the dead-letter queue.
  visibility_timeout_seconds = 300
}

resource "aws_iam_role_policy" "case_intake" {
  count = var.enable_case_gmail ? 1 : 0
  name  = "${local.name}-case-intake"
  # The case service's task role (modules/ecs-service names it after the service).
  role = reverse(split("/", module.service["client-request-case-management"].task_role_arn))[0]
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect   = "Allow"
      Action   = ["sqs:SendMessage", "sqs:ReceiveMessage", "sqs:DeleteMessage", "sqs:ChangeMessageVisibility", "sqs:GetQueueAttributes"]
      Resource = [module.case_intake_queue[0].queue.arn]
    }]
  })
}

# An email that failed five times: it was never sorted, so no case was opened for it.
resource "aws_cloudwatch_metric_alarm" "case_intake_dead_letter" {
  count               = var.enable_case_gmail ? 1 : 0
  alarm_name          = "${local.name}-case-intake-dead-letter"
  alarm_description   = "An email could not be sorted into a case after 5 tries; see the case service logs, fix the cause, then redrive."
  comparison_operator = "GreaterThanThreshold"
  evaluation_periods  = 1
  metric_name         = "ApproximateNumberOfMessagesVisible"
  namespace           = "AWS/SQS"
  period              = 60
  statistic           = "Maximum"
  threshold           = 0
  treat_missing_data  = "notBreaching"
  dimensions = {
    QueueName = module.case_intake_queue[0].dead_letter.name
  }

  alarm_actions = [aws_sns_topic.alarms.arn]
}

# Emails waiting longer than 15 minutes: no worker is taking them (tasks stopped, or every poll failing).
resource "aws_cloudwatch_metric_alarm" "case_intake_age" {
  count               = var.enable_case_gmail && !var.paused ? 1 : 0
  alarm_name          = "${local.name}-case-intake-age"
  alarm_description   = "New emails have waited over 15 minutes to be sorted into cases."
  comparison_operator = "GreaterThanThreshold"
  evaluation_periods  = 1
  metric_name         = "ApproximateAgeOfOldestMessage"
  namespace           = "AWS/SQS"
  period              = 300
  statistic           = "Maximum"
  threshold           = 900
  treat_missing_data  = "notBreaching"
  dimensions = {
    QueueName = module.case_intake_queue[0].queue.name
  }

  alarm_actions = [aws_sns_topic.alarms.arn]
}
