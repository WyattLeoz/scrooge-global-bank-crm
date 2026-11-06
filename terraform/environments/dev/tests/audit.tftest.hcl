mock_provider "aws" {
  mock_data "aws_iam_policy_document" {
    defaults = { json = "{\"Version\":\"2012-10-17\",\"Statement\":[]}" }
  }
  mock_data "aws_caller_identity" {
    defaults = { account_id = "123456789012" }
  }
}
mock_provider "aws" {
  alias = "edge"
  mock_data "aws_acm_certificate" {
    defaults = { arn = "arn:aws:acm:us-east-1:123456789012:certificate/site" }
  }
}

run "customer_managed_encryption_omits_sqs_managed_argument" {
  command = plan

  module {
    source = "../../modules/sqs"
  }

  variables {
    name        = "audit-encryption-test"
    kms_key_arn = "arn:aws:kms:ap-southeast-1:123456789012:key/00000000-0000-0000-0000-000000000001"
  }

  assert {
    # Check the configured argument; the resource attribute is provider-computed
    # when omitted and therefore cannot be asserted null during a plan.
    condition = (
      aws_sqs_queue.main.kms_master_key_id == var.kms_key_arn
      && aws_sqs_queue.dead_letter.kms_master_key_id == var.kms_key_arn
      && local.queue_encryption.sqs_managed_sse_enabled == null
    )
    error_message = "KMS-encrypted queues must omit sqs_managed_sse_enabled, including false, because the provider treats these arguments as mutually exclusive."
  }
}

run "default_queues_keep_sqs_managed_encryption" {
  command = plan

  module {
    source = "../../modules/sqs"
  }

  variables {
    name = "default-encryption-test"
  }

  assert {
    condition = (
      local.queue_encryption.kms_master_key_id == null
      && aws_sqs_queue.main.sqs_managed_sse_enabled == true
      && aws_sqs_queue.dead_letter.sqs_managed_sse_enabled == true
    )
    error_message = "Queues without a customer-managed key must retain SQS-managed encryption."
  }
}

run "durable_audit_pipeline" {
  command = plan

  assert {
    condition = (
      aws_lambda_function.audit_ingestion.runtime == "python3.13"
      && aws_lambda_function.audit_ingestion.timeout == 30
      && aws_lambda_event_source_mapping.audit_ingestion.maximum_batching_window_in_seconds == 240
      && contains(aws_lambda_event_source_mapping.audit_ingestion.function_response_types, "ReportBatchItemFailures")
      && module.queue["audit"].visibility_timeout_seconds >= 420
    )
    error_message = "Audit ingestion needs partial batch retries and visibility covering six function timeouts plus the batching window."
  }

  assert {
    condition = (
      local.service_environment["client-management"].CRM_CLIENT_AUDIT_EVENTBRIDGE_ENABLED == "true"
      && local.service_environment["engagement-outreach"].CRM_OUTREACH_AUDIT_EVENTBRIDGE_ENABLED == "true"
      && local.service_environment["client-request-case-management"].CRM_AUDIT_PUBLISHING_ENABLED == "true"
    )
    error_message = "Every business service must publish its outbox directly to EventBridge."
  }

  assert {
    condition = alltrue([
      for source in ["crm.user-management", "crm.client-management", "crm.client-request-case-management", "crm.engagement-outreach", "crm.lake-exporter"] :
      contains(jsondecode(aws_cloudwatch_event_rule.audit.event_pattern).source, source)
    ])
    error_message = "The audit rule must route every audited source, the lake included, to ingestion."
  }
}
