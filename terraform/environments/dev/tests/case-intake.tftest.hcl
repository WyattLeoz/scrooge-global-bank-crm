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
      arn = "arn:aws:sqs:ap-southeast-1:123456789012:scrooge-crm-dev-case-intake"
      url = "https://sqs.ap-southeast-1.amazonaws.com/123456789012/scrooge-crm-dev-case-intake"
    }
  }
}
mock_provider "aws" {
  alias = "edge"
  mock_data "aws_acm_certificate" {
    defaults = { arn = "arn:aws:acm:us-east-1:123456789012:certificate/site" }
  }
}

run "case_intake_is_absent_without_gmail" {
  command = plan
  assert {
    condition = (length(module.case_intake_queue) == 0 && length(aws_iam_role_policy.case_intake) == 0
      && length(aws_cloudwatch_metric_alarm.case_intake_dead_letter) == 0 && length(aws_cloudwatch_metric_alarm.case_intake_age) == 0
    && !contains(keys(local.service_environment["client-request-case-management"]), "CRM_GMAIL_INTAKE_QUEUE_URL"))
    error_message = "The intake queue, its permissions and alarms exist only with Gmail switched on."
  }
}

run "case_intake_queue_with_gmail" {
  command = plan
  variables {
    enable_case_gmail = true
  }
  assert {
    condition     = module.case_intake_queue[0].queue.name == "${local.name}-case-intake" && module.case_intake_queue[0].visibility_timeout_seconds == 300
    error_message = "case-intake must give the worker 300 s per email before it is delivered again."
  }
  assert {
    condition     = local.service_environment["client-request-case-management"].CRM_GMAIL_INTAKE_QUEUE_URL == module.case_intake_queue[0].queue.url
    error_message = "The case service must be told the intake queue, or Fetch sorts emails in the request again."
  }
  assert {
    condition = (aws_iam_role_policy.case_intake[0].role == "scrooge-crm-dev-client-request-case-management"
      && toset(jsondecode(aws_iam_role_policy.case_intake[0].policy).Statement[0].Action) == toset(["sqs:SendMessage", "sqs:ReceiveMessage", "sqs:DeleteMessage", "sqs:ChangeMessageVisibility", "sqs:GetQueueAttributes"])
    && jsondecode(aws_iam_role_policy.case_intake[0].policy).Statement[0].Resource == [module.case_intake_queue[0].queue.arn])
    error_message = "Only the case service's task role may send to and take from the intake queue."
  }
  assert {
    condition = (aws_cloudwatch_metric_alarm.case_intake_dead_letter[0].dimensions.QueueName == module.case_intake_queue[0].dead_letter.name
      && aws_cloudwatch_metric_alarm.case_intake_dead_letter[0].threshold == 0
      && aws_cloudwatch_metric_alarm.case_intake_age[0].threshold == 900
    && contains(aws_cloudwatch_metric_alarm.case_intake_dead_letter[0].alarm_actions, aws_sns_topic.alarms.arn))
    error_message = "A dead-lettered email, or emails waiting over 15 minutes, must raise an alarm."
  }
}

run "case_intake_age_alarm_is_off_while_paused" {
  command = plan
  variables {
    enable_case_gmail = true
    paused            = true
  }
  assert {
    condition     = length(module.case_intake_queue) == 1 && length(aws_cloudwatch_metric_alarm.case_intake_age) == 0
    error_message = "Paused, no task takes from the queue, so only the age alarm goes; the queue keeps its messages."
  }
}
