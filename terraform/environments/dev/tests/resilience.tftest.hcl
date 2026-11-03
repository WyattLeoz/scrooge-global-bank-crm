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
}
mock_provider "aws" {
  alias = "edge"
}

run "backups_every_12_hours_with_a_copy_in_sydney_where_allowed" {
  command = plan
  variables {
    enable_cross_region_backup = true
  }
  override_resource {
    target          = aws_backup_vault.copy[0]
    override_during = plan
    values          = { arn = "arn:aws:backup:ap-southeast-2:123456789012:backup-vault:scrooge-crm-dev-backup-copy" }
  }
  assert {
    condition     = module.aurora.configuration.backup_retention_period == 7
    error_message = "Aurora keeps 7 days of automated backups for point-in-time restore."
  }
  assert {
    condition = (one(aws_backup_plan.main.rule).schedule == "cron(0 0/12 * * ? *)"
      && one(aws_backup_plan.main.rule).target_vault_name == aws_backup_vault.main.name
    && one(one(aws_backup_plan.main.rule).lifecycle).delete_after == 7)
    error_message = "AWS Backup runs every 12 hours into this region's vault and keeps a week."
  }
  assert {
    condition = (length(one(aws_backup_plan.main.rule).copy_action) == 1
      && one(one(aws_backup_plan.main.rule).copy_action).destination_vault_arn == "arn:aws:backup:ap-southeast-2:123456789012:backup-vault:scrooge-crm-dev-backup-copy"
      && aws_backup_vault.copy[0].region == "ap-southeast-2"
    && aws_kms_key.backup_copy[0].region == "ap-southeast-2")
    error_message = "Every recovery point is copied to a vault in ap-southeast-2, encrypted with that region's key."
  }
  assert {
    condition     = keys(local.backup_resources) == ["audit", "aurora", "documents"]
    error_message = "The backup covers the Aurora cluster, the audit table and the documents bucket."
  }
}

run "dev_defaults_allow_destroy" {
  command = plan
  assert {
    condition = (!module.aurora.configuration.deletion_protection && module.aurora.configuration.skip_final_snapshot
      && aws_backup_vault.main.force_destroy
    && aws_s3_bucket.documents.force_destroy && !aws_dynamodb_table.audit.deletion_protection_enabled)
    error_message = "Dev must stay destroyable: no Aurora or audit-table deletion protection, no final snapshot, and vaults and buckets that empty themselves."
  }
}

run "production_settings_keep_the_data" {
  command = plan
  variables {
    aurora_deletion_protection   = true
    aurora_final_snapshot        = true
    aurora_backup_retention_days = 35
    backup_force_destroy         = false
    enable_cross_region_backup   = true
  }
  assert {
    condition = (module.aurora.configuration.deletion_protection && !module.aurora.configuration.skip_final_snapshot
      && module.aurora.configuration.backup_retention_period == 35
    && !aws_backup_vault.main.force_destroy && !aws_backup_vault.copy[0].force_destroy)
    error_message = "The production switches protect the cluster and keep the vaults' recovery points."
  }
}

# The account's service control policy denies every region but ap-southeast-1, so by default nothing is made
# outside it.
run "no_copy_outside_the_region_by_default" {
  command = plan
  assert {
    condition     = length(aws_backup_vault.copy) == 0 && length(aws_kms_key.backup_copy) == 0 && length(one(aws_backup_plan.main.rule).copy_action) == 0
    error_message = "By default there is no second vault, key or copy rule outside ap-southeast-1."
  }
}

run "reject_short_aurora_retention" {
  command = plan
  variables {
    aurora_backup_retention_days = 1
  }
  expect_failures = [var.aurora_backup_retention_days]
}

run "rebuild_in_sydney" {
  command = plan
  variables {
    aws_region                 = "ap-southeast-2"
    availability_zones         = ["ap-southeast-2a", "ap-southeast-2b"]
    backup_region              = "ap-southeast-1"
    enable_cross_region_backup = true
  }
  assert {
    condition     = length(module.network.application_subnet_ids) == 2 && aws_backup_vault.copy[0].region == "ap-southeast-1"
    error_message = "A disaster-recovery rebuild plans in Sydney and copies its backups back to Singapore."
  }
}

run "reject_zones_outside_the_region" {
  command = plan
  variables {
    aws_region    = "ap-southeast-2"
    backup_region = "ap-southeast-1"
  }
  expect_failures = [var.availability_zones]
}

run "reject_copies_to_the_same_region" {
  command = plan
  variables {
    backup_region = "ap-southeast-1"
  }
  expect_failures = [var.backup_region]
}

run "aurora_adds_readers_on_reader_cpu" {
  command = plan
  override_resource {
    target          = module.aurora.aws_rds_cluster.main
    override_during = plan
    values          = { endpoint = "writer.example", reader_endpoint = "reader.example", master_user_secret = [{ secret_arn = "arn:aws:secretsmanager:ap-southeast-1:123456789012:secret:rds", kms_key_id = "k", secret_status = "active" }] }
  }
  assert {
    condition = (module.aurora.reader_scaling.min == 1 && module.aurora.reader_scaling.max == 2
      && module.aurora.reader_scaling.resource_id == "cluster:scrooge-crm-dev-aurora"
    && module.aurora.reader_scaling.metric == "RDSReaderAverageCPUUtilization")
    error_message = "Aurora Auto Scaling keeps 1 to 2 readers on the dev cluster, tracking reader CPU."
  }
  assert {
    condition     = startswith(local.service_environment["client-management"].DB_READER_URL, "jdbc:postgresql://reader.example:5432/client_management?sslmode=verify-full") && startswith(local.service_environment["client-management"].DB_URL, "jdbc:postgresql://writer.example:5432/")
    error_message = "Client Management reads transaction lists and client search from the reader endpoint, over verified TLS."
  }
}

run "paused_dev_keeps_one_reader" {
  command = plan
  variables {
    paused = true
  }
  assert {
    condition     = module.aurora.reader_scaling.max == 1
    error_message = "Pausing removes any reader Aurora Auto Scaling added."
  }
}

run "client_management_caches_transaction_pages_in_valkey" {
  command = plan
  override_resource {
    target          = module.valkey[0].aws_elasticache_replication_group.main
    override_during = plan
    values          = { primary_endpoint_address = "master.valkey.example" }
  }
  assert {
    condition = (local.service_environment["client-management"].CRM_VALKEY_HOST == "master.valkey.example"
      && local.service_environment["client-management"].CRM_VALKEY_TLS == "true"
      && local.transaction_import_environment.CRM_VALKEY_HOST == "master.valkey.example"
    && local.transaction_import_environment.CRM_VALKEY_TLS == "true")
    error_message = "Client Management and the importer, which clears the cache after each run, both reach Valkey over TLS."
  }
}

run "paused_dev_has_no_cache" {
  command = plan
  variables {
    paused = true
  }
  assert {
    condition     = length(module.valkey) == 0 && local.service_environment["client-management"].CRM_VALKEY_HOST == ""
    error_message = "Paused dev removes Valkey, and the services' cache setting is empty, which turns the cache off."
  }
}

run "dev_calls_bedrock_through_privatelink" {
  command = plan
  assert {
    condition     = keys(module.network.interface_endpoints) == ["bedrock-runtime"] && module.network.interface_endpoints["bedrock-runtime"].private_dns_enabled
    error_message = "Running dev reaches Bedrock through its interface endpoint only; the others are opt-in."
  }
}

run "all_interface_endpoints_on_request" {
  command = plan
  variables {
    enable_interface_endpoints = true
  }
  assert {
    condition     = toset(keys(module.network.interface_endpoints)) == toset(["bedrock-runtime", "ecr.api", "ecr.dkr", "secretsmanager", "logs", "sqs", "sts"])
    error_message = "enable_interface_endpoints adds ECR, Secrets Manager, Logs, SQS and STS."
  }
}

run "paused_dev_has_no_interface_endpoints" {
  command = plan
  variables {
    paused = true
  }
  assert {
    condition     = length(module.network.interface_endpoints) == 0 && module.network.endpoint_security_group_id == null
    error_message = "Nothing runs while paused, so the endpoints go."
  }
}

run "services_scale_on_cpu_memory_and_requests" {
  command = plan
  variables {
    enable_lake = true
  }
  assert {
    condition = alltrue([for service in module.service : (toset(keys(service.scaling_policies)) == toset(["cpu", "memory", "requests"])
      && service.scaling_policies["cpu"].metric == "ECSServiceAverageCPUUtilization"
      && service.scaling_policies["memory"].metric == "ECSServiceAverageMemoryUtilization"
    && service.scaling_policies["requests"].metric == "ALBRequestCountPerTarget")])
    error_message = "Every CRM service scales on CPU, memory and load balancer requests per task."
  }
  assert {
    condition = (toset(keys(aws_appautoscaling_policy.lake_agent)) == toset(["cpu", "memory", "requests"])
      && one(one(aws_appautoscaling_policy.lake_agent["requests"].target_tracking_scaling_policy_configuration).predefined_metric_specification).predefined_metric_type == "ALBRequestCountPerTarget"
    && aws_appautoscaling_target.lake_agent["enabled"].max_capacity == 0)
    error_message = "The lake agent has the same three policies, and no capacity until services start."
  }
}

run "lake_agent_scales_once_started" {
  command = plan
  variables {
    enable_lake        = true
    start_services     = true
    service_image_tags = { user-management = "0123456789abcdef0123456789abcdef01234567", client-management = "0123456789abcdef0123456789abcdef01234567", client-request-case-management = "0123456789abcdef0123456789abcdef01234567", engagement-outreach = "0123456789abcdef0123456789abcdef01234567", lake-exporter = "0123456789abcdef0123456789abcdef01234567" }
    tools_image_tag    = "0123456789abcdef0123456789abcdef01234567"
  }
  assert {
    condition     = aws_appautoscaling_target.lake_agent["enabled"].min_capacity == 2 && aws_appautoscaling_target.lake_agent["enabled"].max_capacity == 4
    error_message = "A running lake agent keeps 2 tasks and may grow to 4."
  }
}

run "alarms_reach_the_alarm_email" {
  command = plan
  variables {
    alarm_email = "ops@example.com"
  }
  assert {
    condition     = aws_sns_topic_subscription.alarm_email[0].protocol == "email" && aws_sns_topic_subscription.alarm_email[0].endpoint == "ops@example.com"
    error_message = "alarm_email subscribes to the alarms topic."
  }
  assert {
    condition = (toset(keys(aws_cloudwatch_metric_alarm.alb_5xx)) == toset(["HTTPCode_Target_5XX_Count", "HTTPCode_ELB_5XX_Count"])
      && aws_cloudwatch_metric_alarm.alb_latency.metric_name == "TargetResponseTime" && aws_cloudwatch_metric_alarm.alb_latency.extended_statistic == "p95"
      && aws_cloudwatch_metric_alarm.aurora_cpu.metric_name == "CPUUtilization" && aws_cloudwatch_metric_alarm.aurora_cpu.namespace == "AWS/RDS"
      && aws_cloudwatch_metric_alarm.aurora_replica_lag.metric_name == "AuroraReplicaLagMaximum"
    && toset(keys(aws_cloudwatch_metric_alarm.document_dead_letter)) == toset(["document-reads", "document-readings", "client-onboarding-readings"]))
    error_message = "Alarms cover load balancer 5xx and latency, Aurora CPU and reader lag, and the three document dead-letter queues."
  }
}

# The body is jsonencode() of these widgets, so it is valid JSON; the names inside are only known after apply.
run "dashboard_has_every_panel" {
  command = plan
  variables {
    enable_lake = true
  }
  assert {
    condition = (length(local.dashboard_widgets) == 14
      && alltrue([for widget in local.dashboard_widgets : contains(["metric", "log"], widget.type) && widget.x + widget.width <= 24])
      && length([for widget in local.dashboard_widgets : widget if widget.type == "metric"]) == 12
    && aws_cloudwatch_dashboard.main.dashboard_name == "scrooge-crm-dev")
    error_message = "The dashboard has the traffic, service, Aurora, audit-pipeline, import and lake panels on a 24-column grid."
  }
}

run "no_alarm_email_by_default" {
  command = plan
  assert {
    condition     = length(aws_sns_topic_subscription.alarm_email) == 0
    error_message = "Without alarm_email nothing subscribes."
  }
}

run "bedrock_budget_warns_at_half_and_four_fifths" {
  command = plan
  assert {
    condition = (aws_budgets_budget.bedrock.limit_amount == "100" && aws_budgets_budget.bedrock.time_unit == "MONTHLY"
      && tolist(one(aws_budgets_budget.bedrock.cost_filter).values) == tolist(["Amazon Bedrock"])
    && toset([for notification in aws_budgets_budget.bedrock.notification : notification.threshold]) == toset([50, 80]))
    error_message = "A monthly Bedrock budget of USD 100 alerts the alarms topic at 50% and 80%."
  }
}

run "audit_table_is_append_only" {
  command = plan
  override_resource {
    target          = aws_dynamodb_table.audit
    override_during = plan
    values = {
      arn = "arn:aws:dynamodb:ap-southeast-1:123456789012:table/scrooge-crm-dev-audit"
    }
  }
  variables {
    audit_deletion_protection = true
  }
  assert {
    condition = (jsondecode(aws_dynamodb_resource_policy.audit.policy).Statement == [{
      Sid       = "AuditRecordsAreAppendOnly"
      Effect    = "Deny"
      Principal = "*"
      Action    = ["dynamodb:UpdateItem", "dynamodb:DeleteItem", "dynamodb:BatchWriteItem", "dynamodb:PartiQLUpdate", "dynamodb:PartiQLDelete"]
      Resource  = "arn:aws:dynamodb:ap-southeast-1:123456789012:table/scrooge-crm-dev-audit"
    }] && aws_dynamodb_resource_policy.audit.resource_arn == "arn:aws:dynamodb:ap-southeast-1:123456789012:table/scrooge-crm-dev-audit")
    error_message = "The audit table denies every principal any update or delete of a record."
  }
  assert {
    condition     = aws_dynamodb_table.audit.deletion_protection_enabled
    error_message = "The production switch protects the audit table from deletion."
  }
}

run "schedules_retry_then_dead_letter" {
  command = plan
  variables {
    enable_lake                  = true
    enable_transaction_simulator = true
  }
  assert {
    condition = alltrue([for schedule in [
      { target = one(aws_scheduler_schedule.transaction_import["enabled"].target), age = 240 },
      { target = one(aws_scheduler_schedule.bank_file_producer["enabled"].target), age = 600 },
      { target = one(aws_scheduler_schedule.lake_export["enabled"].target), age = 600 },
      { target = one(aws_scheduler_schedule.lake_judge["enabled"].target), age = 3600 },
      ] : one(schedule.target.retry_policy).maximum_retry_attempts == 2
      && one(schedule.target.retry_policy).maximum_event_age_in_seconds == schedule.age
    && length(schedule.target.dead_letter_config) == 1])
    error_message = "Each schedule retries a failed start twice, within its max age, then sends it to the schedule DLQ."
  }
  assert {
    condition = (keys(aws_iam_role_policy.schedule_dead_letter) == ["bank-file-producer", "lake", "transaction-import"]
    && aws_sqs_queue.schedule_dead_letter.sqs_managed_sse_enabled && aws_cloudwatch_metric_alarm.schedule_dead_letter.threshold == 0)
    error_message = "Every schedule role may send to the encrypted schedule DLQ, and the DLQ alarms on any message."
  }
}

run "failed_sign_in_batches_are_kept" {
  command = plan
  assert {
    condition = (aws_lambda_function_event_invoke_config.sign_in_events.maximum_retry_attempts == 2
      && aws_lambda_function_event_invoke_config.sign_in_events.maximum_event_age_in_seconds == 3600
      && length(one(aws_lambda_function_event_invoke_config.sign_in_events.destination_config).on_failure) == 1
    && aws_sqs_queue.sign_in_events_failed.message_retention_seconds == 1209600)
    error_message = "A sign-in batch that still fails after two retries goes to the failed-batch queue, kept 14 days."
  }
}

run "waf_blocks_bad_reputation_and_injection" {
  command = plan
  assert {
    condition = (tolist(module.api_edge.waf.rules) == tolist(["ip-reputation", "common", "known-bad-inputs", "sql-injection", "rate"])
    && tolist(module.api_edge.waf.managed_groups) == tolist(["AWSManagedRulesAmazonIpReputationList", "AWSManagedRulesCommonRuleSet", "AWSManagedRulesKnownBadInputsRuleSet", "AWSManagedRulesSQLiRuleSet"]))
    error_message = "The web ACL has the reputation, common, bad-input, SQL injection and rate rules."
  }
  assert {
    condition = (tolist(module.api_edge.waf.count_only["sql-injection"]) == tolist(["SQLiExtendedPatterns_BODY", "SQLi_BODY"])
      && tolist(module.api_edge.waf.count_only["common"]) == tolist(["SizeRestrictions_BODY"])
    && length(module.api_edge.waf.count_only["known-bad-inputs"]) == 0 && length(module.api_edge.waf.count_only["ip-reputation"]) == 0)
    error_message = "Only the body-inspecting rules count instead of block (SQL injection in bodies and the body-size rule), so uploads pass."
  }
  assert {
    condition     = module.api_edge.waf.log_group == null && length(module.api_edge.waf.logged_actions) == 0
    error_message = "WAF logging is off by default: the account's service control policy denies CloudWatch Logs in us-east-1."
  }
}

run "waf_logs_without_tokens_where_allowed" {
  command = plan
  variables {
    enable_waf_logging = true
  }
  assert {
    condition = (startswith(module.api_edge.waf.log_group, "aws-waf-logs-")
      && contains(module.api_edge.waf.redacted_headers, "authorization")
    && tolist(module.api_edge.waf.logged_actions) == tolist(["BLOCK", "COUNT"]))
    error_message = "With logging on, blocked and counted requests go to aws-waf-logs-* with Authorization redacted."
  }
}

run "legal_entity_comes_from_the_input" {
  command = plan
  variables {
    legal_entity_id              = "sg-retail"
    enable_transaction_simulator = true
  }
  assert {
    condition = (local.service_environment["client-management"].CRM_LEGAL_ENTITY_ID == "sg-retail"
      && local.service_environment["user-management"].LEGAL_ENTITY_ID == "sg-retail"
      && local.transaction_import_environment.CRM_LEGAL_ENTITY_ID == "sg-retail"
    && jsondecode(aws_secretsmanager_secret_version.simulator["core-banking-roster"].secret_string).legalEntityId == "sg-retail")
    error_message = "Every service, the import and the simulator roster use legal_entity_id."
  }
}

run "legal_entity_must_fit_the_columns" {
  command = plan
  variables {
    legal_entity_id = "sg entity!"
  }
  expect_failures = [var.legal_entity_id]
}

run "unused_queue_and_bucket_are_gone" {
  command = plan
  assert {
    condition     = keys(module.queue) == ["audit"] && keys(aws_s3_bucket.private) == ["frontend"]
    error_message = "Only the audit queue and the frontend bucket remain; the notifications queue and engagement-models bucket are removed."
  }
}
