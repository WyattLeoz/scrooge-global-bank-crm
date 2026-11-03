# Failed staff sign-ins, from Cognito's own sign-in log (module.cognito: Plus tier, threat protection
# audit-only, user-activity log). A subscription filter passes each failed SignIn event to a small Lambda
# (lambdas/sign-in-events), which sends only what the audit needs (event ID, user name, time, response,
# challenges and risk decision) to the sign-in-events queue. User Management polls the queue and audits
# LOGIN_FAILED. The IP address and device stay only in the 30-day log group. Delivery is best effort.

module "sign_in_queue" {
  source      = "../../modules/sqs"
  name        = "${local.name}-sign-in-events"
  kms_key_arn = aws_kms_key.main.arn
}

data "archive_file" "sign_in_events" {
  type        = "zip"
  source_dir  = "${path.module}/../../../lambdas/sign-in-events"
  excludes    = ["tests", "README.md", ".gitignore", "**/__pycache__/**", "**/*.pyc"]
  output_path = "${path.module}/.build/sign-in-events.zip"
}

resource "aws_iam_role" "sign_in_events" {
  name               = "${local.name}-sign-in-events"
  assume_role_policy = data.aws_iam_policy_document.lambda_trust.json
}

resource "aws_iam_role_policy_attachment" "sign_in_events_logs" {
  role       = aws_iam_role.sign_in_events.name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AWSLambdaBasicExecutionRole"
}

resource "aws_iam_role_policy" "sign_in_events" {
  role = aws_iam_role.sign_in_events.id
  policy = jsonencode({
    Version = "2012-10-17", Statement = [
      { Effect = "Allow", Action = ["sqs:SendMessage"], Resource = [module.sign_in_queue.queue.arn, aws_sqs_queue.sign_in_events_failed.arn] },
      # Sending to a queue encrypted with the main key.
      { Effect = "Allow", Action = ["kms:GenerateDataKey", "kms:Decrypt"], Resource = [aws_kms_key.main.arn] },
    ]
  })
}

resource "aws_cloudwatch_log_group" "sign_in_events" {
  name              = "/aws/lambda/${local.name}-sign-in-events"
  retention_in_days = 30
  kms_key_id        = aws_kms_key.main.arn
}

resource "aws_lambda_function" "sign_in_events" {
  function_name    = "${local.name}-sign-in-events"
  role             = aws_iam_role.sign_in_events.arn
  runtime          = "python3.13"
  handler          = "sign_in_events.handler.handler"
  filename         = data.archive_file.sign_in_events.output_path
  source_code_hash = data.archive_file.sign_in_events.output_base64sha256
  timeout          = 30
  memory_size      = 128

  environment {
    variables = {
      QUEUE_URL = module.sign_in_queue.queue.url
    }
  }

  depends_on = [
    aws_iam_role_policy.sign_in_events,
    aws_iam_role_policy_attachment.sign_in_events_logs,
    aws_cloudwatch_log_group.sign_in_events,
  ]
}

# CloudWatch Logs invokes the function asynchronously. Lambda retries a failed batch twice within an hour,
# then sends the invocation record, with the batch of log events, here, so a failed batch is kept rather than
# lost. The record carries the raw Cognito events (IP address and device included), so the queue uses the main
# key and keeps them 14 days, less than the log group's 30. It is not redriven to the sign-in queue: replay
# a batch by fixing the cause and invoking the function with the record's requestPayload.
resource "aws_sqs_queue" "sign_in_events_failed" {
  name                      = "${local.name}-sign-in-events-failed"
  message_retention_seconds = 1209600
  receive_wait_time_seconds = 20
  kms_master_key_id         = aws_kms_key.main.arn
}

resource "aws_sqs_queue_policy" "sign_in_events_failed" {
  queue_url = aws_sqs_queue.sign_in_events_failed.url
  policy = jsonencode({
    Version = "2012-10-17", Statement = [{
      Sid       = "DenyInsecureTransport", Effect = "Deny", Principal = "*", Action = "sqs:*"
      Resource  = aws_sqs_queue.sign_in_events_failed.arn
      Condition = { Bool = { "aws:SecureTransport" = "false" } }
    }]
  })
}

resource "aws_lambda_function_event_invoke_config" "sign_in_events" {
  function_name                = aws_lambda_function.sign_in_events.function_name
  maximum_retry_attempts       = 2
  maximum_event_age_in_seconds = 3600
  destination_config {
    on_failure {
      destination = aws_sqs_queue.sign_in_events_failed.arn
    }
  }

  depends_on = [aws_iam_role_policy.sign_in_events]
}

resource "aws_lambda_permission" "sign_in_events" {
  statement_id   = "AllowCognitoUserActivityLog"
  action         = "lambda:InvokeFunction"
  function_name  = aws_lambda_function.sign_in_events.function_name
  principal      = "logs.${var.aws_region}.amazonaws.com"
  source_arn     = "${module.cognito.user_activity_log_group.arn}:*"
  source_account = data.aws_caller_identity.current.account_id
}

locals {
  sign_in_failure_pattern = "{ $.message.eventType = \"SignIn\" && $.message.eventResponse = \"Fail\" }"
}

resource "aws_cloudwatch_log_subscription_filter" "sign_in_failures" {
  name            = "${local.name}-sign-in-failures"
  log_group_name  = module.cognito.user_activity_log_group.name
  filter_pattern  = local.sign_in_failure_pattern
  destination_arn = aws_lambda_function.sign_in_events.arn
  depends_on      = [aws_lambda_permission.sign_in_events]
}
