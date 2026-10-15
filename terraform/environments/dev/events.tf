resource "aws_cloudwatch_event_bus" "main" {
  name = "${local.name}-events"
}







resource "aws_sns_topic" "textract" {
  name = "${local.name}-textract-complete"
}

resource "aws_sns_topic_subscription" "textract" {
  topic_arn            = aws_sns_topic.textract.arn
  protocol             = "sqs"
  endpoint             = module.queue["document-jobs"].queue.arn
  raw_message_delivery = true
}

resource "aws_sqs_queue_policy" "textract" {
  queue_url = module.queue["document-jobs"].queue.url
  policy = jsonencode({
    Version = "2012-10-17", Statement = [{
      Effect = "Allow", Principal = {
        Service = "sns.amazonaws.com"
      },
      Action = "sqs:SendMessage", Resource = module.queue["document-jobs"].queue.arn, Condition = {
        ArnEquals = {
          "aws:SourceArn" = aws_sns_topic.textract.arn
        }
      }
      }
    ]
    }
  )
}

resource "aws_sns_topic" "alarms" {
  name = "${local.name}-alarms"
}
