mock_provider "aws" {
  mock_data "aws_iam_policy_document" {
    defaults = { json = "{\"Version\":\"2012-10-17\",\"Statement\":[]}" }
  }
  mock_data "aws_caller_identity" {
    defaults = { account_id = "123456789012" }
  }
  mock_resource "aws_cloudfront_distribution" {
    override_during = plan
    defaults = {
      domain_name = "dev.example.cloudfront.net"
    }
  }
  mock_resource "aws_sns_topic" {
    override_during = plan
    defaults = {
      arn = "arn:aws:sns:ap-southeast-1:123456789012:scrooge-crm-dev-alarms"
    }
  }
}
mock_provider "aws" {
  alias = "edge"
  mock_data "aws_acm_certificate" {
    defaults = { arn = "arn:aws:acm:us-east-1:123456789012:certificate/site" }
  }
}

run "ai_fallback_rate_alarm_and_dashboard" {
  command = plan
  assert {
    condition = (aws_cloudwatch_metric_alarm.ai_fallback_rate.threshold == 20
      && aws_cloudwatch_metric_alarm.ai_fallback_rate.comparison_operator == "GreaterThanThreshold"
      && aws_cloudwatch_metric_alarm.ai_fallback_rate.treat_missing_data == "notBreaching"
    && contains(aws_cloudwatch_metric_alarm.ai_fallback_rate.alarm_actions, aws_sns_topic.alarms.arn))
    error_message = "Over 20% of Bedrock calls failing must alarm on the alarms topic, and no calls must not."
  }
  assert {
    condition = (length(aws_cloudwatch_metric_alarm.ai_fallback_rate.metric_query) == 6
      && alltrue([for q in aws_cloudwatch_metric_alarm.ai_fallback_rate.metric_query :
    length(q.metric) == 0 || (q.metric[0].namespace == "CRM/AI" && q.metric[0].metric_name == "Calls" && q.metric[0].dimensions.outcome == q.id)]))
    error_message = "The fallback rate is worked out from CRM/AI Calls by outcome, the metrics the services write."
  }
  assert {
    condition     = aws_cloudwatch_dashboard.ai.dashboard_name == "scrooge-crm-dev-ai" && length(jsondecode(aws_cloudwatch_dashboard.ai.dashboard_body).widgets) == 5
    error_message = "The AI dashboard shows calls by outcome, fallback rate, latency, tokens and calls by feature."
  }
}
