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
  mock_resource "aws_iam_role" {
    override_during = plan
    defaults = {
      arn = "arn:aws:iam::123456789012:role/scrooge-crm-dev-client-request-case-management"
    }
  }
  mock_resource "aws_sns_topic" {
    override_during = plan
    defaults = {
      arn = "arn:aws:sns:ap-southeast-1:123456789012:scrooge-crm-dev-alarms"
    }
  }
  mock_resource "aws_sqs_queue" {
    override_during = plan
    defaults = {
      arn = "arn:aws:sqs:ap-southeast-1:123456789012:scrooge-crm-dev-client-erasure"
      url = "https://sqs.ap-southeast-1.amazonaws.com/123456789012/scrooge-crm-dev-client-erasure"
    }
  }
}
mock_provider "aws" {
  alias = "edge"
  mock_data "aws_acm_certificate" {
    defaults = { arn = "arn:aws:acm:us-east-1:123456789012:certificate/site" }
  }
}

run "client_erasure_reaches_every_service_with_a_copy" {
  command = plan
  assert {
    condition = (jsondecode(aws_cloudwatch_event_rule.client_erased.event_pattern).source == ["crm.client-management"]
    && jsondecode(aws_cloudwatch_event_rule.client_erased.event_pattern)["detail-type"] == ["client.erased"])
    error_message = "Only Client Management's client.erased events may reach the erasure queues."
  }
  assert {
    condition     = toset(keys(aws_cloudwatch_event_target.client_erased)) == toset(["cases", "outreach"]) && module.client_erasure_queue["cases"].queue.name == "${local.name}-client-erasure-cases" && module.client_erasure_queue["outreach"].queue.name == "${local.name}-client-erasure-outreach"
    error_message = "The case service and Engagement & Outreach each need their own erasure queue."
  }
  assert {
    condition     = local.service_environment["client-request-case-management"].CRM_CLIENT_ERASURE_QUEUE_URL == module.client_erasure_queue["cases"].queue.url && local.service_environment["engagement-outreach"].CRM_CLIENT_ERASURE_QUEUE_URL == module.client_erasure_queue["outreach"].queue.url
    error_message = "Each consumer must be told its erasure queue, or erasures wait in the queue unread."
  }
  assert {
    condition     = toset(keys(aws_cloudwatch_metric_alarm.client_erasure_dead_letter)) == toset(["cases", "outreach", "routing"])
    error_message = "An erasure that never finishes must raise an alarm, for each consumer and for routing."
  }
}
