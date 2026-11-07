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
  mock_data "aws_acm_certificate" {
    defaults = { arn = "arn:aws:acm:us-east-1:123456789012:certificate/site" }
  }
}
run "default_disposable_environment" {
  command = plan
  assert {
    condition     = local.service_environment["client-management"].CRM_USER_MANAGEMENT_TIMEOUT == "1s"
    error_message = "Client Management must give each User Management check 1 s, within the application's 5 s maximum."
  }
  assert {
    condition = (
      module.service["client-management"].configuration.cpu == "1024" &&
      module.service["client-management"].configuration.memory == "2048" &&
      module.service["user-management"].configuration.cpu == "1024" &&
      module.service["user-management"].configuration.memory == "2048" &&
      module.service["client-request-case-management"].configuration.cpu == "512" &&
      module.service["client-request-case-management"].configuration.memory == "1024"
    )
    error_message = "Client Management and User Management must run on 1 vCPU and 2 GiB; other services keep 0.5 vCPU and 1 GiB."
  }
  assert {
    condition     = local.service_environment["client-management"].CRM_ONBOARDING_PORTAL_URL == "${local.website_url}/onboard/verify" && local.website_url == "https://crm.example.com"
    error_message = "Onboarding email links must point to the verification page at the site domain."
  }
  assert {
    condition     = local.extra_secrets["client-management"].CRM_SES_FROM_ADDRESS == data.aws_secretsmanager_secret.operator["sender-address"].arn
    error_message = "Client Management must use the existing operator sender-address secret for SES."
  }
  assert {
    condition     = local.implemented["engagement-outreach"].database == "engagement_outreach" && local.implemented["engagement-outreach"].schema == "engagement_outreach" && local.routes["engagement-outreach"].priority == 40 && toset(local.routes["engagement-outreach"].paths) == toset(["/api/v1/outreach", "/api/v1/outreach/*", "/api/v1/follow-ups"])
    error_message = "Outreach needs its isolated Aurora database/schema and public-only ALB route."
  }
  assert {
    condition     = local.service_environment["engagement-outreach"].CRM_OUTREACH_MODE == "integrated" && !contains(keys(local.service_environment["engagement-outreach"]), "CRM_OUTREACH_SNAPSHOT_SYNC_ENABLED") && local.service_environment["engagement-outreach"].CRM_OUTREACH_DEMO_SEED == "false" && local.common_environment.SPRING_FLYWAY_ENABLED == "false" && local.service_environment["engagement-outreach"].SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE == "3"
    error_message = "Outreach must start integrated without demo data, runtime DDL or a client snapshot sync, and with capacity for its job locks."
  }
  assert {
    condition = (
      local.service_environment["user-management"].DB_POOL_MAX == "20" &&
      local.service_environment["user-management"].SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE == "20" &&
      local.service_environment["user-management"].DB_POOL_MIN == local.service_environment["user-management"].DB_POOL_MAX &&
      local.service_environment["user-management"].SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE == local.service_environment["user-management"].SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE
    )
    error_message = "The User Management burst experiment must render a fully warm 20-connection pool through both configuration aliases."
  }
  assert {
    condition = (
      local.service_environment["client-management"].SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE == "20" &&
      local.service_environment["client-management"].DB_POOL_MAX == "20" &&
      local.service_environment["client-management"].SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE == "5" &&
      local.service_environment["client-management"].DB_POOL_MIN == "5"
    )
    error_message = "Client Management must render a 20-connection pool with 5 idle through both configuration aliases."
  }
  assert {
    condition = alltrue([for name in ["client-request-case-management", "engagement-outreach"] : (
      merge(local.common_environment, local.service_environment[name]).SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE == "5"
    )])
    error_message = "The pool experiment must not raise another service's effective database connection limit."
  }
  assert {
    condition     = toset(local.machine_scopes["outreach-service"]) == toset(["user-management/authorization.check", "user-management/audit-events.write", "client-management/internal.access"]) && alltrue([for scope in ["engagement-outreach/outreach.read", "engagement-outreach/outreach.write"] : contains(module.cognito.pre_token_scopes, scope)])
    error_message = "Outreach must use dedicated machine scopes and staff read/write scopes."
  }
  assert {
    condition = local.additional_routes == {
      client-accounts     = { service = "client-management", priority = 31, paths = ["/api/v1/accounts", "/api/v1/accounts/*"] }
      client-transactions = { service = "client-management", priority = 32, paths = ["/api/v1/transactions", "/api/v1/transactions/*"] }
      public-onboarding   = { service = "client-management", priority = 33, paths = ["/api/v1/public/onboarding", "/api/v1/public/onboarding/*"] }
      client-admin-reads  = { service = "client-management", priority = 34, paths = ["/api/v1/audit-records/*", "/api/v1/import-runs", "/api/v1/import-runs/*"] }
    }
    error_message = "Dev must route accounts, transactions, public onboarding and the admin audit-record and import-run reads to consolidated Client Management."
  }
  assert {
    condition     = toset(local.routes["user-management"].paths) == toset(["/api/v1/users", "/api/v1/users/*", "/api/v1/audit-events*", "/api/v1/password-reset-requests", "/api/v1/password-reset-completions"])
    error_message = "Dev must route the anonymous password reset requests to User Management, or Forgot password returns 404."
  }
  assert {
    condition     = toset(local.routes["client-management"].paths) == toset(["/api/v1/clients", "/api/v1/clients/*", "/api/v1/client-reassignments", "/api/v1/client-reassignments/*"])
    error_message = "Dev must route client reassignments to Client Management, or client handover returns 404."
  }
  assert {
    condition = alltrue([
      aws_s3_bucket_public_access_block.documents.block_public_acls, aws_s3_bucket_public_access_block.documents.block_public_policy,
      aws_s3_bucket_public_access_block.documents.ignore_public_acls, aws_s3_bucket_public_access_block.documents.restrict_public_buckets,
      one(aws_s3_bucket_server_side_encryption_configuration.documents.rule).apply_server_side_encryption_by_default[0].sse_algorithm == "aws:kms",
      one(aws_s3_bucket_lifecycle_configuration.documents.rule).expiration[0].days == 90,
    ])
    error_message = "Documents must be private, encrypted with the main key and deleted after the retention period."
  }
  assert {
    condition = (one(aws_s3_bucket_notification.documents.queue).filter_prefix == "cases/"
      && aws_lambda_function.document_reader.runtime == "python3.13" && aws_lambda_function.document_reader.handler == "reader.handler.handler"
      && aws_lambda_function.document_reader.environment[0].variables.MODEL_ID == "apac.amazon.nova-pro-v1:0"
      && contains(aws_lambda_event_source_mapping.document_reader.function_response_types, "ReportBatchItemFailures")
      && aws_lambda_function.document_reader.timeout >= 240 && aws_lambda_function.document_reader.timeout < 300
    && one(aws_lambda_event_source_mapping.document_reader.scaling_config).maximum_concurrency == 5)
    error_message = "New attachments must queue a read by the document reader Lambda, which retries only the files that failed."
  }
  assert {
    condition     = local.service_environment["client-request-case-management"].CRM_DOCUMENTS_PROVIDER == "reader"
    error_message = "The case service must read attachments through the document reader."
  }
  assert {
    condition     = module.aurora.configuration.skip_final_snapshot && !module.aurora.configuration.writer_public
    error_message = "Dev must have one private disposable Aurora writer."
  }
  assert {
    condition     = module.aurora.configuration.writer_az != module.aurora.configuration.reader_az && !module.aurora.configuration.reader_public && module.valkey[0].configuration.node_count == 2 && module.valkey[0].configuration.automatic_failover && module.valkey[0].configuration.multi_az
    error_message = "Database and cache replicas must support failover across both AZs."
  }
  assert {
    condition     = length(module.service) == 4 && contains(keys(module.service), "client-request-case-management") && alltrue([for service in module.service : service.configuration.desired_count == 0])
    error_message = "User, Client, Case and Outreach services are provisioned by default, initially at zero tasks."
  }
  assert {
    condition     = module.internal_alb.internal
    error_message = "ALB must be private."
  }
  assert {
    condition     = length(aws_ecs_task_definition.migration) == 4 && length(aws_secretsmanager_secret.database) == 10
    error_message = "Separate migrations and runtime/migrator secrets are required (two of them are Vexa's, as the notetaker is on by default)."
  }
  assert {
    condition     = !contains(keys(data.aws_secretsmanager_secret.operator), "gmail") && length(module.service) == 4 && alltrue([for service in module.service : service.configuration.suspended])
    error_message = "Default provisioning must skip optional lookups and prevent premature autoscaling."
  }
}

run "machine_clients_for_case_and_lake" {
  command = plan
  override_resource {
    target          = module.cognito.aws_cognito_user_pool_client.human
    override_during = plan
    values          = { id = "human-client" }
  }
  override_resource {
    target          = module.cognito.aws_cognito_user_pool_client.machine["case-service"]
    override_during = plan
    values          = { id = "case-client", client_secret = "case-secret" }
  }
  override_resource {
    target          = module.cognito.aws_cognito_user_pool_client.machine["lake-agent"]
    override_during = plan
    values          = { id = "lake-client", client_secret = "lake-secret" }
  }
  override_resource {
    target          = aws_secretsmanager_secret_version.machine["case-machine"]
    override_during = plan
    values          = { arn = "arn:aws:secretsmanager:ap-southeast-1:123456789012:secret:case-machine" }
  }
  assert {
    condition     = local.machine_scopes["case-service"] == ["user-management/authorization.check"] && local.machine_scopes["lake-agent"] == ["user-management/authorization.check"]
    error_message = "The case service and the lake agent may only ask for authorization checks."
  }
  assert {
    condition = (local.service_environment["user-management"].COGNITO_CASE_SERVICE_CLIENT_ID == "case-client"
      && local.service_environment["user-management"].COGNITO_LAKE_AGENT_CLIENT_ID == "lake-client"
      && local.service_environment["client-request-case-management"].CRM_USER_MANAGEMENT_CLIENT_ID == "case-client"
      && local.service_environment["client-request-case-management"].CRM_COGNITO_ALLOWED_CLIENT_IDS == "human-client"
    && local.extra_secrets["client-request-case-management"].CRM_USER_MANAGEMENT_CLIENT_SECRET == "arn:aws:secretsmanager:ap-southeast-1:123456789012:secret:case-machine:client_secret::")
    error_message = "Case Desk must accept only staff tokens and ask User Management with its own machine client, whose stored secret its tasks wait for."
  }
  assert {
    condition     = jsondecode(aws_secretsmanager_secret_version.machine["case-machine"].secret_string).client_secret == "case-secret" && jsondecode(aws_secretsmanager_secret_version.machine["lake-machine"].secret_string).client_secret == "lake-secret"
    error_message = "Terraform must store each new machine client's own secret."
  }
  assert {
    condition     = local.service_environment["client-management"].CRM_COGNITO_ALLOWED_CLIENT_IDS == "human-client"
    error_message = "Client Management's user-token list holds only the staff app client; Outreach has its own setting."
  }
}
run "start_user_and_client_without_optional_images" {
  command = plan
  variables {
    start_services  = true
    tools_image_tag = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    service_image_tags = {
      user-management                = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      client-management              = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      client-request-case-management = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      engagement-outreach            = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    }
  }
  assert {
    condition     = length(module.service) == 4 && alltrue([for service in module.service : service.configuration.desired_count == 2]) && contains(module.cognito.human_client.explicit_auth_flows, "ALLOW_USER_PASSWORD_AUTH") && !module.cognito.human_client.generate_secret
    error_message = "The minimal dev release must support the real frontend login and two tasks per enabled service."
  }
}

run "started_services" {
  command = plan
  variables {
    service_image_tags = {
      user-management                = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      client-management              = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      client-request-case-management = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      engagement-outreach            = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    }
    tools_image_tag = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    start_services  = true
  }
  assert {
    condition     = length(module.service) == 4 && alltrue([for service in module.service : service.configuration.desired_count == 2]) && alltrue([for service in module.service : service.configuration.min_capacity == 2 && service.configuration.max_capacity == 10])
    error_message = "Started services run two tasks and scale up to ten."
  }
  assert {
    condition     = !contains(keys(local.service_environment["client-management"]), "CRM_TRANSACTION_TOKEN_URI")
    error_message = "Absent transaction integration must stay disabled, without partial OAuth settings."
  }
}

run "reject_start_without_enabled_images" {
  command = plan
  variables {
    start_services  = true
    tools_image_tag = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
  }
  expect_failures = [var.service_image_tags]
}

run "case_service_gmail_is_opt_in" {
  command = plan
  variables {
    enable_case_gmail = true
  }
  assert {
    condition     = contains(keys(data.aws_secretsmanager_secret.operator), "gmail") && contains(keys(local.extra_secrets["client-request-case-management"]), "CRM_GMAIL_GOOGLE_CLIENT_ID")
    error_message = "Gmail credentials come from the operator/gmail secret only when enabled."
  }
}

run "staff_tokens_carry_client_management_scopes" {
  command = plan
  assert {
    condition     = join(" ", module.cognito.pre_token_scopes) == "client-management/clients.read client-management/clients.write client-management/accounts.read client-management/accounts.write engagement-outreach/outreach.read engagement-outreach/outreach.write"
    error_message = "Staff sign-in tokens must carry the scopes Client Management requires."
  }
}

run "outreach_private_origins_and_runtime_secrets" {
  command = plan
  assert {
    condition     = local.service_environment["engagement-outreach"].CRM_OUTREACH_ALLOWED_PRIVATE_HTTP_ORIGINS == "http://user-management.crm.local:8080,http://client-management.crm.local:8080,http://client-request-case-management.crm.local:8080" && local.service_environment["engagement-outreach"].CRM_OUTREACH_CASE_MANAGEMENT_BASE_URL == "http://client-request-case-management.crm.local:8080" && toset(keys(local.extra_secrets["engagement-outreach"])) == toset(["CRM_OUTREACH_MACHINE_CLIENT_SECRET", "CRM_OUTREACH_AUDIT_KEY"]) && local.database_environment["engagement-outreach"].password == "CRM_OUTREACH_DB_PASSWORD" && contains(keys(aws_secretsmanager_secret.runtime), "outreach-audit") && contains(keys(aws_secretsmanager_secret.runtime), "outreach-machine")
    error_message = "Outreach needs exact private origins and runtime secret injection rather than plaintext credentials."
  }
}

run "staff_seed_secret_is_used_only_when_present" {
  command = plan
  override_data {
    target = data.aws_secretsmanager_secrets.staff
    values = { arns = ["arn:aws:secretsmanager:ap-southeast-1:123456789012:secret:scrooge-crm/operator/staff-abc123"] }
  }
  assert {
    condition     = local.service_environment["user-management"]["STAFF_SEED_SECRET_ID"] == "arn:aws:secretsmanager:ap-southeast-1:123456789012:secret:scrooge-crm/operator/staff-abc123"
    error_message = "The bootstrap must be told where the staff list is when the secret exists."
  }
}

run "dev_plans_without_a_staff_secret" {
  command = plan
  override_data {
    target = data.aws_secretsmanager_secrets.staff
    values = { arns = [] }
  }
  assert {
    condition     = !contains(keys(local.service_environment["user-management"]), "STAFF_SEED_SECRET_ID")
    error_message = "Without the staff secret, dev must still plan and simply seed nobody."
  }
}

run "paused_keeps_state_and_stops_paid_compute" {
  command = plan
  variables {
    paused = true
  }
  assert {
    condition     = length(module.network.nat_gateway_ids) == 0 && length(module.valkey) == 0 && module.aurora.configuration.min_capacity == 0
    error_message = "Pausing must remove NAT and cache and let Aurora scale to zero."
  }
  assert {
    condition     = length(module.service) == 4 && alltrue([for service in module.service : service.configuration.desired_count == 0])
    error_message = "Pausing keeps the services defined (and the website address) with no running tasks."
  }
}

run "lake_is_opt_in" {
  command = plan
  assert {
    condition     = length(aws_s3tables_table_bucket.lake) == 0 && length(aws_scheduler_schedule.lake_export) == 0 && length(aws_glue_catalog.s3tables) == 0 && length(aws_dynamodb_table.lake_agent) == 0 && output.deployment.lake_setup_task == null
    error_message = "Without enable_lake there is no table bucket, schedule, catalog or setup task."
  }
}

run "lake_exports_on_a_schedule_once_started" {
  command = plan
  override_resource {
    target          = module.aurora.aws_rds_cluster.main
    override_during = plan
    values          = { endpoint = "writer.example", reader_endpoint = "reader.example", master_user_secret = [{ secret_arn = "arn:aws:secretsmanager:ap-southeast-1:123456789012:secret:rds", kms_key_id = "k", secret_status = "active" }] }
  }
  variables {
    enable_lake     = true
    start_services  = true
    tools_image_tag = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    service_image_tags = {
      user-management                = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      client-management              = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      client-request-case-management = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      engagement-outreach            = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      lake-exporter                  = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    }
  }
  assert {
    condition     = aws_scheduler_schedule.lake_export["enabled"].state == "ENABLED" && aws_scheduler_schedule.lake_export["enabled"].schedule_expression == "rate(15 minutes)"
    error_message = "A started environment with the lake exports every 15 minutes."
  }
  assert {
    condition     = aws_s3tables_namespace.crm["enabled"].namespace == "crm" && length(aws_secretsmanager_secret.lake) == 2 && length(module.service) == 4
    error_message = "The lake adds its bucket, namespace and two secrets, and none of the CRM services."
  }
  assert {
    condition     = aws_ecs_service.lake_agent["enabled"].desired_count == 2 && aws_lb_target_group.lake_agent["enabled"].health_check[0].path == "/api/v1/lake/health" && aws_lb_listener_rule.lake_agent["enabled"].priority == 45
    error_message = "A started environment runs two lake agents behind /api/v1/lake."
  }
  assert {
    condition     = aws_dynamodb_table.lake_agent["enabled"].name == "scrooge-crm-dev-lake-agent" && aws_dynamodb_table.lake_agent["enabled"].ttl[0].attribute_name == "expires" && aws_dynamodb_table.lake_agent["enabled"].point_in_time_recovery[0].enabled
    error_message = "The lake agent keeps its state in its own table, where cached answers and running questions expire."
  }
  assert {
    condition     = aws_scheduler_schedule.lake_judge["enabled"].state == "ENABLED" && aws_scheduler_schedule.lake_judge["enabled"].schedule_expression == "cron(0 2 * * ? *)" && aws_scheduler_schedule.lake_judge["enabled"].schedule_expression_timezone == "Asia/Singapore"
    error_message = "A started environment with the lake runs the online judge at 2am Singapore time."
  }
  assert {
    condition     = local.lake_audit_environment == [{ name = "LAKE_AUDIT_EVENT_BUS", value = "scrooge-crm-dev-events" }, { name = "LAKE_LEGAL_ENTITY_ID", value = "sg" }]
    error_message = "The lake agent and the exporter send their audit events to the CRM bus, for the deployment's legal entity."
  }
  assert {
    condition     = local.lake_audit_statement.Action == ["events:PutEvents"] && local.lake_audit_statement.Condition.StringEquals["events:source"] == "crm.lake-exporter" && local.lake_audit_statement.Condition.StringEquals["events:detail-type"] == "CRM Audit Event"
    error_message = "The lake may put only audit events on the bus, and only as crm.lake-exporter."
  }
  assert {
    condition     = local.lake_database_hosts == { setup = "writer.example", export = "reader.example" }
    error_message = "The scheduled export reads from the Aurora reader endpoint; the setup task, which makes the login, uses the writer."
  }
}

run "lake_schedule_is_off_while_paused" {
  command = plan
  variables {
    enable_lake = true
    paused      = true
  }
  assert {
    condition     = aws_scheduler_schedule.lake_export["enabled"].state == "DISABLED" && aws_scheduler_schedule.lake_judge["enabled"].state == "DISABLED"
    error_message = "A paused environment has no NAT, so the export and judge schedules must be off."
  }
  assert {
    condition     = aws_ecs_service.lake_agent["enabled"].desired_count == 0
    error_message = "A paused environment runs no lake agent."
  }
}

run "simulator_is_absent_by_default" {
  command = plan
  assert {
    condition = alltrue([
      length(aws_ecs_task_definition.bank_file_producer) == 0, length(aws_scheduler_schedule.bank_file_producer) == 0,
      length(aws_iam_role.bank_file_producer) == 0, length(aws_cloudwatch_log_group.simulator) == 0,
      length(data.aws_ecr_repository.core_banking_simulator) == 0, !contains(keys(aws_secretsmanager_secret.runtime), "core-banking-roster"),
      length(aws_vpc.bank) == 0, length(aws_subnet.bank) == 0, length(aws_security_group.bank_simulator) == 0,
      length(aws_lambda_function.bank_upload) == 0, length(aws_lambda_function_url.bank_upload) == 0,
      length(aws_s3_bucket_cors_configuration.bank_files) == 0, output.bank_upload_url == null,
    ])
    error_message = "Without enable_transaction_simulator there is no synthetic bank: no producer, schedule, log group, roster secret, bank network or upload page."
  }
  assert {
    condition = alltrue([
      length(aws_s3_bucket.bank_files) == 1, length(aws_ecs_task_definition.transaction_import) == 1, length(aws_iam_role.transaction_import) == 1,
      length(aws_scheduler_schedule.transaction_import) == 1, aws_scheduler_schedule.transaction_import["enabled"].state == "DISABLED",
      length(aws_iam_role.seed_demo) == 1, contains(keys(aws_secretsmanager_secret.runtime), "transaction-import-db"),
      length(aws_secretsmanager_secret.runtime) == 14,
    ])
    error_message = "The bank-files bucket, the import task and its schedule (off until services start) and the seed's role exist without the synthetic bank."
  }
  assert {
    condition     = !contains(keys(output.deployment), "simulator_service") && !contains(keys(local.service_environment["client-management"]), "CRM_CORE_BANKING_BASE_URL")
    error_message = "There is no simulator service to restart, and Client Management starts without a core-banking URL."
  }
}

run "bank_upload_page_is_the_banks" {
  command = plan
  variables {
    enable_transaction_simulator = true
  }
  override_resource {
    target          = aws_kms_key.main
    override_during = plan
    values          = { arn = "arn:aws:kms:ap-southeast-1:123456789012:key/main" }
  }
  override_resource {
    target          = aws_subnet.bank_private
    override_during = plan
    values          = { id = "subnet-bank-private" }
  }
  override_resource {
    target          = aws_security_group.bank_upload
    override_during = plan
    values          = { id = "sg-bank-upload" }
  }
  override_resource {
    target          = aws_vpc.bank
    override_during = plan
    values          = { id = "vpc-bank" }
  }
  override_resource {
    target          = aws_route_table.bank_private
    override_during = plan
    values          = { id = "rtb-bank-private" }
  }
  override_resource {
    target          = aws_route_table.bank
    override_during = plan
    values          = { id = "rtb-bank-public" }
  }
  override_resource {
    target          = aws_vpc_endpoint.bank_s3
    override_during = plan
    values          = { prefix_list_id = "pl-s3" }
  }
  override_resource {
    target          = aws_lambda_function_url.bank_upload
    override_during = plan
    values          = { function_url = "https://abc123.lambda-url.ap-southeast-1.on.aws/" }
  }
  assert {
    condition = alltrue([
      aws_lambda_function.bank_upload["enabled"].vpc_config[0].subnet_ids == toset(["subnet-bank-private"]),
      aws_lambda_function.bank_upload["enabled"].vpc_config[0].security_group_ids == toset(["sg-bank-upload"]),
      aws_security_group.bank_upload["enabled"].vpc_id == "vpc-bank",
      aws_lambda_function.bank_upload["enabled"].reserved_concurrent_executions == 5,
      !contains(keys(aws_lambda_function.bank_upload["enabled"].environment[0].variables), "ACCESS_CODE_SHA256"),
    ])
    error_message = "The upload page runs in the bank's private subnets with its own security group, at most 5 at a time, with no access code."
  }
  assert {
    condition = alltrue([
      [for subnet in aws_subnet.bank_private : subnet.cidr_block] == ["10.200.10.0/24", "10.200.11.0/24"],
      length(aws_route.bank_internet) == 1, aws_route.bank_internet["enabled"].route_table_id == "rtb-bank-public",
      aws_vpc_endpoint.bank_s3["enabled"].vpc_endpoint_type == "Gateway",
      aws_vpc_endpoint.bank_s3["enabled"].route_table_ids == toset(["rtb-bank-private"]),
      jsondecode(aws_vpc_endpoint.bank_s3["enabled"].policy).Statement[0].Resource == ["arn:aws:s3:::scrooge-crm-dev-${data.aws_caller_identity.current.account_id}-bank-files/*"],
      aws_vpc_security_group_egress_rule.bank_upload_s3["enabled"].prefix_list_id == "pl-s3",
      aws_vpc_security_group_egress_rule.bank_upload_s3["enabled"].from_port == 443,
    ])
    error_message = "The page's subnets have no internet route: only an S3 gateway endpoint that reaches the bank-files bucket, on 443."
  }
  assert {
    condition = (jsondecode(aws_iam_role_policy.bank_upload["enabled"].policy).Statement == [
      { Effect = "Allow", Action = ["s3:PutObject"], Resource = ["arn:aws:s3:::scrooge-crm-dev-${data.aws_caller_identity.current.account_id}-bank-files/inbound/upload_*"] },
      { Effect = "Allow", Action = ["s3:GetObject"], Resource = ["arn:aws:s3:::scrooge-crm-dev-${data.aws_caller_identity.current.account_id}-bank-files/roster/core-banking-roster.json"] },
      { Effect = "Allow", Action = ["kms:GenerateDataKey", "kms:Decrypt"], Resource = ["arn:aws:kms:ap-southeast-1:123456789012:key/main"] },
    ])
    error_message = "The page can only put new upload_ objects in inbound/ and read the roster: no list, delete or other read."
  }
  assert {
    condition = alltrue([
      aws_lambda_function_url.bank_upload["enabled"].authorization_type == "NONE",
      aws_lambda_permission.bank_upload_url["enabled"].function_url_auth_type == "NONE",
      aws_lambda_permission.bank_upload_invoke["enabled"].invoked_via_function_url,
      output.bank_upload_url == "https://abc123.lambda-url.ap-southeast-1.on.aws/",
      length([for s in data.archive_file.bank_upload.source : s if startswith(s.filename, "scenarios/")]) == 15,
    ])
    error_message = "The page is a public function URL, packaged with the repository's 15 scenario files."
  }
  assert {
    condition = (one(aws_s3_bucket_cors_configuration.bank_files["enabled"].cors_rule).allowed_origins == toset(["https://abc123.lambda-url.ap-southeast-1.on.aws"])
    && one(aws_s3_bucket_cors_configuration.bank_files["enabled"].cors_rule).allowed_methods == toset(["PUT"]))
    error_message = "Only the bank's page may upload to the bucket from a browser, and only with PUT."
  }
}

run "bank_files_feed_the_scheduled_import" {
  command = plan
  variables {
    enable_transaction_simulator = true
    start_services               = true
    tools_image_tag              = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    service_image_tags = {
      user-management                = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      client-management              = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      client-request-case-management = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      engagement-outreach            = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    }
  }
  # Known at plan, so the policies and container definitions below can be read.
  override_resource {
    target          = aws_kms_key.main
    override_during = plan
    values          = { arn = "arn:aws:kms:ap-southeast-1:123456789012:key/main" }
  }
  override_resource {
    target          = aws_secretsmanager_secret.runtime
    override_during = plan
    values          = { arn = "arn:aws:secretsmanager:ap-southeast-1:123456789012:secret:runtime" }
  }
  override_resource {
    target          = aws_iam_role.transaction_import
    override_during = plan
    values          = { arn = "arn:aws:iam::123456789012:role/scrooge-crm-dev-transaction-import" }
  }
  override_resource {
    target          = aws_iam_role.execution
    override_during = plan
    values          = { arn = "arn:aws:iam::123456789012:role/scrooge-crm-dev-execution" }
  }
  override_resource {
    target          = aws_ecs_cluster.main
    override_during = plan
    values          = { arn = "arn:aws:ecs:ap-southeast-1:123456789012:cluster/scrooge-crm-dev" }
  }
  override_resource {
    target          = aws_ecs_task_definition.transaction_import
    override_during = plan
    values          = { arn = "arn:aws:ecs:ap-southeast-1:123456789012:task-definition/scrooge-crm-dev-transaction-import:1", arn_without_revision = "arn:aws:ecs:ap-southeast-1:123456789012:task-definition/scrooge-crm-dev-transaction-import" }
  }
  override_resource {
    target          = aws_iam_role.bank_file_producer_execution
    override_during = plan
    values          = { arn = "arn:aws:iam::123456789012:role/scrooge-crm-dev-bank-file-producer-execution", name = "scrooge-crm-dev-bank-file-producer-execution" }
  }
  override_resource {
    target          = aws_iam_role.bank_file_producer
    override_during = plan
    values          = { arn = "arn:aws:iam::123456789012:role/scrooge-crm-dev-bank-file-producer" }
  }
  assert {
    condition = alltrue([
      aws_ecs_task_definition.bank_file_producer["enabled"].execution_role_arn == "arn:aws:iam::123456789012:role/scrooge-crm-dev-bank-file-producer-execution",
      aws_iam_role_policy_attachment.bank_file_producer_execution["enabled"].policy_arn == "arn:aws:iam::aws:policy/service-role/AmazonECSTaskExecutionRolePolicy",
    ])
    error_message = "The bank pulls its image and writes its log with an execution role of its own, never the CRM's, which can read the CRM's secrets."
  }
  override_resource {
    target          = aws_subnet.bank
    override_during = plan
    values          = { id = "subnet-bank" }
  }
  override_resource {
    target          = aws_security_group.bank_simulator
    override_during = plan
    values          = { id = "sg-bank-simulator" }
  }
  override_resource {
    target          = aws_vpc.bank
    override_during = plan
    values          = { id = "vpc-bank" }
  }
  assert {
    condition = alltrue([
      aws_vpc.bank["enabled"].cidr_block == "10.200.0.0/16",
      { for zone, subnet in aws_subnet.bank : zone => subnet.cidr_block } == { "ap-southeast-1a" = "10.200.0.0/24", "ap-southeast-1b" = "10.200.1.0/24" },
      aws_route.bank_internet["enabled"].destination_cidr_block == "0.0.0.0/0",
      length(aws_default_security_group.bank["enabled"].ingress) == 0, length(aws_default_security_group.bank["enabled"].egress) == 0,
    ])
    error_message = "The bank has its own VPC, apart from the CRM's 10.0.0.0/16, with a subnet in each zone, a route out through its own internet gateway and an empty default group."
  }
  assert {
    condition = alltrue([
      aws_vpc_security_group_egress_rule.bank_simulator_https["enabled"].from_port == 443, aws_vpc_security_group_egress_rule.bank_simulator_https["enabled"].to_port == 443,
      aws_vpc_security_group_egress_rule.bank_simulator_https["enabled"].ip_protocol == "tcp",
      aws_vpc_security_group_egress_rule.bank_simulator_https["enabled"].security_group_id == "sg-bank-simulator",
    ])
    error_message = "The simulator's group lets nothing in and only HTTPS out."
  }
  assert {
    condition = alltrue([
      one(aws_scheduler_schedule.bank_file_producer["enabled"].target[0].ecs_parameters[0].network_configuration).subnets == toset(["subnet-bank"]),
      one(aws_scheduler_schedule.bank_file_producer["enabled"].target[0].ecs_parameters[0].network_configuration).security_groups == toset(["sg-bank-simulator"]),
      one(aws_scheduler_schedule.bank_file_producer["enabled"].target[0].ecs_parameters[0].network_configuration).assign_public_ip,
    ])
    error_message = "The simulator runs in the bank's own subnets and group, outside the CRM's network, with a public IP to reach S3, ECR and its logs."
  }
  assert {
    condition = alltrue([
      aws_s3_bucket.bank_files["enabled"].bucket == "scrooge-crm-dev-123456789012-bank-files",
      aws_s3_bucket_public_access_block.bank_files["enabled"].block_public_acls, aws_s3_bucket_public_access_block.bank_files["enabled"].block_public_policy,
      aws_s3_bucket_public_access_block.bank_files["enabled"].ignore_public_acls, aws_s3_bucket_public_access_block.bank_files["enabled"].restrict_public_buckets,
      one(aws_s3_bucket_ownership_controls.bank_files["enabled"].rule).object_ownership == "BucketOwnerEnforced",
      one(aws_s3_bucket_server_side_encryption_configuration.bank_files["enabled"].rule).apply_server_side_encryption_by_default[0].sse_algorithm == "aws:kms",
      one(aws_s3_bucket_server_side_encryption_configuration.bank_files["enabled"].rule).apply_server_side_encryption_by_default[0].kms_master_key_id == "arn:aws:kms:ap-southeast-1:123456789012:key/main",
      one(aws_s3_bucket_server_side_encryption_configuration.bank_files["enabled"].rule).bucket_key_enabled,
      one(data.aws_iam_policy_document.bank_files["enabled"].statement).effect == "Deny",
      one(one(data.aws_iam_policy_document.bank_files["enabled"].statement).condition).variable == "aws:SecureTransport",
    ])
    error_message = "The bank-files bucket must be private, encrypted with the main key and a bucket key, and refuse anything but HTTPS."
  }
  assert {
    condition = {
      for rule in aws_s3_bucket_lifecycle_configuration.bank_files["enabled"].rule : rule.id => [rule.filter[0].prefix, rule.expiration[0].days] if rule.id != "abort-incomplete-uploads"
      } == {
      expire-processed = ["processed/", 30], expire-failed = ["failed/", 30], expire-produced = ["produced/", 2]
    }
    error_message = "Only processed/ and failed/ expire, after 30 days, and the producer's produced/ markers after 2; inbound/ and processing/ never do."
  }
  assert {
    condition     = one([for rule in aws_s3_bucket_lifecycle_configuration.bank_files["enabled"].rule : rule.abort_incomplete_multipart_upload[0].days_after_initiation if rule.id == "abort-incomplete-uploads"]) == 1
    error_message = "Incomplete uploads are aborted after a day."
  }
  assert {
    condition = jsondecode(aws_iam_role_policy.bank_file_producer["enabled"].policy).Statement == [
      { Effect = "Allow", Action = ["s3:PutObject"], Resource = ["arn:aws:s3:::scrooge-crm-dev-123456789012-bank-files/inbound/*", "arn:aws:s3:::scrooge-crm-dev-123456789012-bank-files/produced/*"] },
      { Effect = "Allow", Action = ["s3:GetObject"], Resource = ["arn:aws:s3:::scrooge-crm-dev-123456789012-bank-files/roster/core-banking-roster.json"] },
      { Effect = "Allow", Action = ["kms:Decrypt", "kms:GenerateDataKey"], Resource = ["arn:aws:kms:ap-southeast-1:123456789012:key/main"] },
    ]
    error_message = "The producer may only put files into inbound/ and its markers into produced/, encrypt them and read the roster object; it cannot list, read another file or delete."
  }
  assert {
    condition = alltrue([
      jsondecode(aws_ecs_task_definition.bank_file_producer["enabled"].container_definitions)[0].entryPoint == ["python", "-u", "files.py", "--once"],
      { for item in jsondecode(aws_ecs_task_definition.bank_file_producer["enabled"].container_definitions)[0].environment : item.name => item.value } == {
        BANK_FILES_BUCKET = "scrooge-crm-dev-123456789012-bank-files", DEMO_ROSTER_KEY = "roster/core-banking-roster.json"
        AWS_REGION        = "ap-southeast-1"
      },
      aws_ecs_task_definition.bank_file_producer["enabled"].cpu == "256", aws_ecs_task_definition.bank_file_producer["enabled"].memory == "512",
    ])
    error_message = "The producer runs files.py once on the simulator image, told the bucket and the roster."
  }
  assert {
    condition = {
      for statement in jsondecode(aws_iam_role_policy.transaction_import["enabled"].policy).Statement : join(",", statement.Action) => {
        resources = statement.Resource, prefixes = try(statement.Condition.StringLike["s3:prefix"], null)
      }
      } == {
      "s3:ListBucket"                   = { resources = ["arn:aws:s3:::scrooge-crm-dev-123456789012-bank-files"], prefixes = ["inbound/*", "processing/*"] }
      "s3:GetObject"                    = { resources = ["arn:aws:s3:::scrooge-crm-dev-123456789012-bank-files/inbound/*", "arn:aws:s3:::scrooge-crm-dev-123456789012-bank-files/processing/*"], prefixes = null }
      "s3:PutObject"                    = { resources = ["arn:aws:s3:::scrooge-crm-dev-123456789012-bank-files/inbound/*", "arn:aws:s3:::scrooge-crm-dev-123456789012-bank-files/processing/*", "arn:aws:s3:::scrooge-crm-dev-123456789012-bank-files/processed/*", "arn:aws:s3:::scrooge-crm-dev-123456789012-bank-files/failed/*"], prefixes = null }
      "s3:DeleteObject"                 = { resources = ["arn:aws:s3:::scrooge-crm-dev-123456789012-bank-files/inbound/*", "arn:aws:s3:::scrooge-crm-dev-123456789012-bank-files/processing/*"], prefixes = null }
      "kms:Decrypt,kms:GenerateDataKey" = { resources = ["arn:aws:kms:ap-southeast-1:123456789012:key/main"], prefixes = null }
    }
    error_message = "The importer may list and read inbound/ and processing/, move files between the prefixes and use the main key, and nothing else."
  }
  assert {
    condition     = aws_ecs_task_definition.transaction_import["enabled"].task_role_arn == "arn:aws:iam::123456789012:role/scrooge-crm-dev-transaction-import" && contains(local.transaction_import_command, "com.scrooge.crm.importer.CoreBankingImportApplication")
    error_message = "The import task must start the headless importer with its own task role."
  }
  assert {
    condition = alltrue([
      local.transaction_import_environment.CRM_BANK_FILES_STORE == "s3",
      local.transaction_import_environment.CRM_BANK_FILES_BUCKET == "scrooge-crm-dev-123456789012-bank-files", local.transaction_import_environment.AWS_REGION == "ap-southeast-1",
      length([for name in keys(local.transaction_import_environment) : name if startswith(name, "CRM_CORE_BANKING_")]) == 0,
      toset(keys(local.transaction_import_secrets)) == toset(["SPRING_DATASOURCE_USERNAME", "SPRING_DATASOURCE_PASSWORD"]),
      !contains(keys(local.service_environment["client-management"]), "CRM_CORE_BANKING_BASE_URL"),
    ])
    error_message = "The import task must read files from the bucket with only its database login, and nothing may still point at the HTTP simulator."
  }
  assert {
    condition     = length(aws_secretsmanager_secret.runtime) == 14 && !contains(keys(aws_secretsmanager_secret.runtime), "core-banking-oauth") && !contains(keys(aws_secretsmanager_secret.runtime), "core-banking-roster") && !contains(keys(output.deployment), "simulator_service")
    error_message = "The synthetic bank adds no secret (its roster is an object in the bucket), no simulator OAuth secret and no simulator service."
  }
  assert {
    condition     = aws_scheduler_schedule.transaction_import["enabled"].state == "ENABLED" && aws_scheduler_schedule.transaction_import["enabled"].schedule_expression == "rate(5 minutes)" && aws_scheduler_schedule.bank_file_producer["enabled"].state == "ENABLED" && aws_scheduler_schedule.bank_file_producer["enabled"].schedule_expression == "cron(1/15 * * * ? *)"
    error_message = "The bank drops a file every 15 minutes and the import runs every 5."
  }
  assert {
    condition     = jsondecode(aws_iam_role_policy.transaction_import_schedule["enabled"].policy).Statement[1].Resource == ["arn:aws:iam::123456789012:role/scrooge-crm-dev-execution", "arn:aws:iam::123456789012:role/scrooge-crm-dev-transaction-import"]
    error_message = "The import schedule must be able to pass the importer's task role, or every run fails to start."
  }
  assert {
    condition     = !contains(keys(local.extra_secrets["client-management"]), "CRM_CORE_BANKING_CLIENT_SECRET") && !contains(keys(local.service_environment["client-management"]), "CRM_IMPORT_TRIGGER_ENABLED")
    error_message = "The website tasks must neither hold the bank credentials nor run the import timer."
  }
  assert {
    condition = jsondecode(aws_iam_role_policy.seed_demo["enabled"].policy).Statement == [
      { Effect = "Allow", Action = ["secretsmanager:DescribeSecret", "secretsmanager:GetSecretValue", "secretsmanager:PutSecretValue"], Resource = ["arn:aws:secretsmanager:ap-southeast-1:123456789012:secret:runtime"] },
      { Effect = "Allow", Action = ["kms:Decrypt", "kms:GenerateDataKey"], Resource = ["arn:aws:kms:ap-southeast-1:123456789012:key/main"] },
      { Effect = "Allow", Action = ["s3:PutObject"], Resource = ["arn:aws:s3:::scrooge-crm-dev-123456789012-bank-files/inbound/demo-history_*", "arn:aws:s3:::scrooge-crm-dev-123456789012-bank-files/roster/core-banking-roster.json"] },
      { Effect = "Allow", Action = ["s3:ListBucket"], Resource = ["arn:aws:s3:::scrooge-crm-dev-123456789012-bank-files"], Condition = { StringLike = { "s3:prefix" = ["inbound/demo-history_*", "processing/*"] } } },
    ]
    error_message = "With the synthetic bank the seed writes the import login and the roster object, may only add demo-history_ files to inbound/, and list only where one may wait."
  }
}

run "simulator_is_off_while_paused" {
  command = plan
  variables {
    enable_transaction_simulator = true
    paused                       = true
  }
  assert {
    condition     = aws_scheduler_schedule.bank_file_producer["enabled"].state == "DISABLED" && aws_scheduler_schedule.transaction_import["enabled"].state == "DISABLED" && length(aws_s3_bucket.bank_files) == 1
    error_message = "A paused environment drops no files and runs no imports, but keeps the bucket."
  }
}

run "independent_artifact_versions" {
  command = plan
  variables {
    service_image_tags = {
      user-management                = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      client-management              = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      client-request-case-management = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      engagement-outreach            = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    }
    migration_image_tags = {
      client-management = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
    }
    tools_image_tag              = "cccccccccccccccccccccccccccccccccccccccc"
    simulator_image_tag          = "dddddddddddddddddddddddddddddddddddddddd"
    enable_transaction_simulator = true
  }
  assert {
    condition     = local.migration_image_tags["client-management"] == "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
    error_message = "Migration tasks must use their independent image revision."
  }
  assert {
    condition     = local.migration_image_tags["user-management"] == "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    error_message = "Legacy releases must fall back to application revisions for migrations."
  }
  assert {
    condition     = local.simulator_image_tag == "dddddddddddddddddddddddddddddddddddddddd"
    error_message = "The simulator must use its own revision rather than the database-tools revision."
  }
  assert {
    condition     = jsondecode(aws_ssm_parameter.release.value).migrations["client-management"] == "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb" && jsondecode(aws_ssm_parameter.release.value).simulator == "dddddddddddddddddddddddddddddddddddddddd"
    error_message = "The saved release must preserve independent migration and simulator versions."
  }
}

run "notetaker_is_on_by_default" {
  command = plan
  assert {
    condition     = var.enable_notetaker && length(aws_ecs_service.vexa) == 1 && length(aws_autoscaling_group.vexa_host) == 1 && length(aws_ecs_service.notetaker_transcription) == 1 && contains(local.boundaries, "vexa")
    error_message = "The notetaker is on unless switched off: Vexa, its host, the transcription service and the vexa database."
  }
  assert {
    condition     = length(aws_cloudwatch_dashboard.notetaker) == 1 && length(aws_cloudwatch_metric_alarm.notetaker) == 3 && length(aws_cloudwatch_log_metric_filter.notetaker) == 8 && length(aws_cloudwatch_query_definition.notetaker_audio_billed) == 1
    error_message = "The notetaker comes with its dashboard, its error alarms and the log counts behind them."
  }
}

run "notetaker_is_absent_when_switched_off" {
  command = plan
  variables {
    enable_notetaker = false
  }
  assert {
    condition     = length(aws_ecs_service.vexa) == 0 && length(aws_autoscaling_group.vexa_host) == 0 && length(aws_ecs_service.notetaker_transcription) == 0 && length(output.deployment.notetaker_services) == 0 && !contains(local.boundaries, "vexa")
    error_message = "Without enable_notetaker there is no Vexa, no EC2 host, no transcription service and no vexa database."
  }
  assert {
    condition     = !contains(keys(local.service_environment["client-request-case-management"]), "CRM_NOTETAKER_PROVIDER") && !contains(keys(local.extra_secrets["client-request-case-management"]), "CRM_NOTETAKER_API_KEY") && length(aws_secretsmanager_secret.runtime) == 10
    error_message = "Without enable_notetaker the case service keeps its notetaker off and gets no Vexa key."
  }
  assert {
    condition     = length(aws_cloudwatch_dashboard.notetaker) == 0 && length(aws_cloudwatch_metric_alarm.notetaker) == 0 && length(aws_cloudwatch_metric_alarm.vexa_host) == 0 && length(aws_cloudwatch_log_metric_filter.notetaker) == 0 && length(aws_cloudwatch_query_definition.notetaker_audio_billed) == 0 && length(aws_appautoscaling_target.notetaker_transcription) == 0
    error_message = "Without enable_notetaker there is nothing to watch or scale."
  }
}

run "notetaker_runs_vexa_on_its_own_host_once_started" {
  command = plan
  variables {
    enable_notetaker = true
    start_services   = true
    tools_image_tag  = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    service_image_tags = {
      user-management                = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      client-management              = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      client-request-case-management = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      engagement-outreach            = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      notetaker-transcription        = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    }
  }
  assert {
    condition     = aws_ecs_service.vexa["enabled"].desired_count == 1 && aws_ecs_service.vexa["enabled"].launch_type == "EC2" && aws_autoscaling_group.vexa_host["enabled"].desired_capacity == 1 && aws_launch_template.vexa_host["enabled"].instance_type == "t3.large"
    error_message = "A started environment runs one Vexa task on its own EC2 host."
  }
  assert {
    condition     = aws_ecs_service.notetaker_transcription["enabled"].desired_count == 2 && aws_ecs_service.notetaker_transcription["enabled"].availability_zone_rebalancing == "ENABLED" && aws_ecs_service.notetaker_transcription["enabled"].launch_type == "FARGATE" && length(module.service) == 4
    error_message = "The transcription service runs 2 Fargate tasks spread across both AZs, and the notetaker adds none of the CRM services."
  }
  assert {
    condition     = aws_appautoscaling_target.notetaker_transcription["enabled"].min_capacity == 2 && aws_appautoscaling_target.notetaker_transcription["enabled"].max_capacity == 6 && !aws_appautoscaling_target.notetaker_transcription["enabled"].suspended_state[0].dynamic_scaling_out_suspended && aws_appautoscaling_policy.notetaker_transcription_cpu["enabled"].target_tracking_scaling_policy_configuration[0].predefined_metric_specification[0].predefined_metric_type == "ECSServiceAverageCPUUtilization"
    error_message = "The transcription service scales from 2 to 6 tasks on CPU, like the CRM services."
  }
  assert {
    condition     = aws_autoscaling_group.vexa_host["enabled"].health_check_type == "EC2" && aws_autoscaling_group.vexa_host["enabled"].health_check_grace_period == 300 && length(module.network.application_subnet_ids) == 2
    error_message = "The Vexa host's group spans both AZs and replaces a host that fails its EC2 status checks."
  }
  assert {
    condition     = aws_cloudwatch_metric_alarm.vexa_host["enabled"].metric_name == "GroupInServiceInstances" && contains(aws_autoscaling_group.vexa_host["enabled"].enabled_metrics, "GroupInServiceInstances") && aws_cloudwatch_metric_alarm.vexa_task["enabled"].metric_name == "RunningTaskCount" && toset(keys(aws_cloudwatch_metric_alarm.notetaker)) == toset(["transcription-5xx", "transcribe-errors", "transcript-not-deleted"])
    error_message = "Alarms watch the Vexa host and task, the transcription service's 5xx and Transcribe's errors."
  }
  assert {
    condition     = aws_vpc_security_group_ingress_rule.vexa["enabled"].from_port == 8056 && aws_vpc_security_group_ingress_rule.vexa["enabled"].to_port == 8056
    error_message = "Only Vexa's gateway port is open, and only to the CRM's tasks."
  }
  assert {
    condition     = local.service_environment["client-request-case-management"].CRM_NOTETAKER_PROVIDER == "vexa" && local.service_environment["client-request-case-management"].CRM_NOTETAKER_BASE_URL == "http://vexa.crm.local:8056" && contains(keys(local.extra_secrets["client-request-case-management"]), "CRM_NOTETAKER_API_KEY")
    error_message = "The case service reaches Vexa inside the VPC with its own key."
  }
  assert {
    condition     = contains(local.boundaries, "vexa") && length(aws_secretsmanager_secret.runtime) == 14 && contains(keys(aws_secretsmanager_secret.database), "vexa/migrator")
    error_message = "The setup task gives Vexa its own database, and the notetaker its three secrets."
  }
  assert {
    condition     = jsondecode(aws_ssm_parameter.release.value).notetaker && tolist(output.deployment.notetaker_services) == tolist(["notetaker-transcription", "vexa"])
    error_message = "The saved release keeps the notetaker on, and the runner checks both of its services."
  }
}

run "vexa_keeps_no_audio" {
  command = plan
  variables {
    enable_notetaker = true
  }
  assert {
    condition     = local.vexa_environment.RECORDING_ENABLED == "false" && !contains(keys(local.vexa_environment), "MINIO_ENDPOINT") && local.vexa_environment.TRANSCRIPTION_SERVICE_URL == "https://notetaker-transcription.crm.local:8443"
    error_message = "Vexa records nothing, has no object storage to put audio in, and sends audio only to the transcription service."
  }
  assert {
    condition     = toset(aws_ecs_task_definition.vexa["enabled"].requires_compatibilities) == toset(["EC2"])
    error_message = "Vexa's Chromium needs 2 GB of shared memory, which only EC2 gives."
  }
}

run "vexa_verifies_auroras_certificate" {
  command = plan
  variables {
    enable_notetaker = true
  }
  assert {
    condition     = local.vexa_environment.PGSSLMODE == "verify-full" && local.vexa_environment.PGSSLROOTCERT == "/etc/vexa-certs/rds-ap-southeast-1-bundle.pem"
    error_message = "Vexa checks Aurora's certificate and name against the RDS bundle, not only encrypting."
  }
  assert {
    # The container definitions hold ARNs unknown at plan; the volume they share is known.
    condition     = one(aws_ecs_task_definition.vexa["enabled"].volume).name == "certs"
    error_message = "Vexa's task has the volume the certs container writes the bundles into."
  }
}

run "vexa_host_has_a_stopped_spare_with_its_image" {
  command = plan
  variables {
    enable_notetaker = true
  }
  assert {
    condition     = one(aws_autoscaling_group.vexa_host["enabled"].warm_pool).pool_state == "Stopped" && one(aws_autoscaling_group.vexa_host["enabled"].warm_pool).min_size == 1 && aws_autoscaling_group.vexa_host["enabled"].max_size == 1
    error_message = "One Vexa host runs and one waits stopped, never two running: a bot's call lives on one host."
  }
  assert {
    condition     = aws_autoscaling_lifecycle_hook.vexa_host_launch["enabled"].lifecycle_transition == "autoscaling:EC2_INSTANCE_LAUNCHING" && aws_autoscaling_lifecycle_hook.vexa_host_launch["enabled"].default_result == "CONTINUE" && aws_autoscaling_lifecycle_hook.vexa_host_launch["enabled"].heartbeat_timeout == 900
    error_message = "The launch hook holds a spare until its image is pulled, and carries on by itself if the boot script fails."
  }
  assert {
    condition     = strcontains(base64decode(aws_launch_template.vexa_host["enabled"].user_data), "ECS_WARM_POOLS_CHECK=true") && strcontains(base64decode(aws_launch_template.vexa_host["enabled"].user_data), "docker pull '${local.vexa_image}'") && strcontains(base64decode(aws_launch_template.vexa_host["enabled"].user_data), "--lifecycle-hook-name ${aws_autoscaling_lifecycle_hook.vexa_host_launch["enabled"].name}")
    error_message = "A spare pulls the pinned Vexa image before it is stopped, stays out of ECS while in the pool, and releases the hook it is held by."
  }
}

run "vexa_reaches_transcription_over_https" {
  command = plan
  variables {
    enable_notetaker = true
  }
  assert {
    condition     = startswith(local.vexa_environment.TRANSCRIPTION_SERVICE_URL, "https://notetaker-transcription.crm.local:") && local.vexa_environment.NODE_EXTRA_CA_CERTS == "/etc/vexa-certs/notetaker-transcription.pem" && local.vexa_environment.SSL_CERT_FILE == "/etc/vexa-certs/ca-bundle.pem"
    error_message = "Vexa's bots (Node) and its meeting API (Python) trust the transcription service's own certificate, over HTTPS."
  }
  assert {
    condition     = tls_self_signed_cert.notetaker_transcription["enabled"].dns_names == tolist(["notetaker-transcription.crm.local"]) && !tls_self_signed_cert.notetaker_transcription["enabled"].is_ca_certificate && contains(tls_self_signed_cert.notetaker_transcription["enabled"].allowed_uses, "server_auth")
    error_message = "The certificate names the service's Cloud Map name only and can't issue others."
  }
  assert {
    condition = aws_vpc_security_group_ingress_rule.notetaker_transcription["enabled"].from_port == 8443 && aws_vpc_security_group_ingress_rule.notetaker_transcription["enabled"].to_port == 8443 && aws_vpc_security_group_ingress_rule.notetaker_transcription["enabled"].cidr_ipv4 == null
    # Security group ids are unknown at plan; the rule names a group, never an address range.
    error_message = "Only Vexa reaches the transcription service's HTTPS port."
  }
  assert {
    condition     = local.vexa_environment.BOT_SPEAKER_SUBMIT_INTERVAL_SEC == "4" && local.vexa_environment.BOT_SPEAKER_MAX_BUFFER_SEC == "20"
    error_message = "Bots re-send a speaker's unsettled audio every 4 seconds, up to 20, not every 2 up to 30: each request is billed."
  }
}

run "notetaker_is_off_while_paused" {
  command = plan
  variables {
    enable_notetaker = true
    paused           = true
  }
  assert {
    condition     = aws_autoscaling_group.vexa_host["enabled"].desired_capacity == 0 && aws_ecs_service.vexa["enabled"].desired_count == 0 && aws_ecs_service.notetaker_transcription["enabled"].desired_count == 0 && aws_appautoscaling_target.notetaker_transcription["enabled"].max_capacity == 0
    error_message = "A paused environment has no NAT, so it runs no notetaker and no Vexa host."
  }
  assert {
    condition     = length(aws_autoscaling_group.vexa_host["enabled"].warm_pool) == 0
    error_message = "A paused environment keeps no spare Vexa host either."
  }
  assert {
    condition     = length(aws_cloudwatch_metric_alarm.vexa_host) == 0 && length(aws_cloudwatch_metric_alarm.vexa_task) == 0
    error_message = "A paused environment raises no alarm for the Vexa host it removed."
  }
}

run "simulator_off_still_imports_once_started" {
  command = plan
  variables {
    start_services  = true
    tools_image_tag = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    service_image_tags = {
      user-management                = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      client-management              = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      client-request-case-management = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
      engagement-outreach            = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    }
  }
  override_resource {
    target          = aws_kms_key.main
    override_during = plan
    values          = { arn = "arn:aws:kms:ap-southeast-1:123456789012:key/main" }
  }
  override_resource {
    target          = aws_secretsmanager_secret.runtime
    override_during = plan
    values          = { arn = "arn:aws:secretsmanager:ap-southeast-1:123456789012:secret:runtime" }
  }
  override_resource {
    target          = module.aurora.aws_rds_cluster.main
    override_during = plan
    values = {
      endpoint           = "aurora.example.internal"
      master_user_secret = [{ secret_arn = "arn:aws:secretsmanager:ap-southeast-1:123456789012:secret:admin", kms_key_id = "", secret_status = "active" }]
    }
  }
  assert {
    condition     = aws_scheduler_schedule.transaction_import["enabled"].state == "ENABLED" && length(aws_scheduler_schedule.bank_file_producer) == 0 && length(aws_s3_bucket.bank_files) == 1
    error_message = "A started environment imports every 5 minutes even without the synthetic bank, which stays absent."
  }
  assert {
    condition     = toset(keys(local.transaction_import_secrets)) == toset(["SPRING_DATASOURCE_USERNAME", "SPRING_DATASOURCE_PASSWORD"]) && local.transaction_import_environment.CRM_BANK_FILES_BUCKET == "scrooge-crm-dev-123456789012-bank-files"
    error_message = "The import task always has its database login and the bucket."
  }
  assert {
    condition = jsondecode(aws_iam_role_policy.seed_demo["enabled"].policy).Statement == [
      { Effect = "Allow", Action = ["secretsmanager:DescribeSecret", "secretsmanager:GetSecretValue", "secretsmanager:PutSecretValue"], Resource = ["arn:aws:secretsmanager:ap-southeast-1:123456789012:secret:runtime"] },
      { Effect = "Allow", Action = ["kms:Decrypt", "kms:GenerateDataKey"], Resource = ["arn:aws:kms:ap-southeast-1:123456789012:key/main"] },
      { Effect = "Allow", Action = ["s3:PutObject"], Resource = ["arn:aws:s3:::scrooge-crm-dev-123456789012-bank-files/inbound/demo-history_*"] },
      { Effect = "Allow", Action = ["s3:ListBucket"], Resource = ["arn:aws:s3:::scrooge-crm-dev-123456789012-bank-files"], Condition = { StringLike = { "s3:prefix" = ["inbound/demo-history_*", "processing/*"] } } },
    ]
    error_message = "Without the synthetic bank the seed writes only the import login, may only add demo-history_ files to inbound/, and list only where one may wait; it can never read or delete a file."
  }
  assert {
    condition = alltrue([
      { for item in jsondecode(aws_ecs_task_definition.seed_demo.container_definitions)[0].environment : item.name => item.value } == {
        DB_HOST           = "aurora.example.internal", DB_SSLMODE = "verify-full", LEGAL_ENTITY_ID = "sg", AWS_REGION = "ap-southeast-1", CRYPTO_KEY_ID = "dev-v1"
        BANK_FILES_BUCKET = "scrooge-crm-dev-123456789012-bank-files", IMPORTER_DB_SECRET_ID = "arn:aws:secretsmanager:ap-southeast-1:123456789012:secret:runtime"
      },
      { for item in jsondecode(aws_ecs_task_definition.seed_demo.container_definitions)[0].secrets : item.name => item.valueFrom } == {
        ADMIN_USERNAME    = "arn:aws:secretsmanager:ap-southeast-1:123456789012:secret:admin:username::"
        ADMIN_PASSWORD    = "arn:aws:secretsmanager:ap-southeast-1:123456789012:secret:admin:password::"
        CLIENT_CRYPTO_KEY = aws_secretsmanager_secret.runtime["client-crypto"].arn, NRIC_INDEX_KEY = aws_secretsmanager_secret.runtime["client-nric-index"].arn
      },
    ])
    error_message = "The seed always gets the bucket, the import login's secret, the key ID and both client keys, and no roster without the synthetic bank."
  }
}

run "import_is_off_while_paused_without_the_simulator" {
  command = plan
  variables {
    paused = true
  }
  assert {
    condition     = aws_scheduler_schedule.transaction_import["enabled"].state == "DISABLED" && length(aws_scheduler_schedule.bank_file_producer) == 0 && length(aws_s3_bucket.bank_files) == 1
    error_message = "A paused environment runs no imports but keeps the bucket."
  }
}

run "nric_index_key_is_its_own_runtime_secret" {
  command = plan
  override_resource {
    target          = aws_kms_key.main
    override_during = plan
    values          = { arn = "arn:aws:kms:ap-southeast-1:123456789012:key/main" }
  }
  override_resource {
    target          = aws_secretsmanager_secret.runtime
    override_during = plan
    values          = { arn = "arn:aws:secretsmanager:ap-southeast-1:123456789012:secret:runtime" }
  }
  assert {
    condition = (aws_secretsmanager_secret.runtime["client-nric-index"].name == "scrooge-crm-dev/runtime/client-nric-index"
      && local.extra_secrets["client-management"].CRM_NRIC_INDEX_KEY == aws_secretsmanager_secret.runtime["client-nric-index"].arn
      && local.extra_secrets["client-management"].CRM_CRYPTO_SECRET_KEY == aws_secretsmanager_secret.runtime["client-crypto"].arn
    && local.service_environment["client-management"].CRM_CRYPTO_KEY_ID == "dev-v1")
    error_message = "Client Management reads the NRIC index key from its own runtime secret, beside the encryption key."
  }
  assert {
    condition = alltrue([for name in ["client-crypto", "client-nric-index", "case-crypto", "verification", "outreach-audit"] : contains(local.generated_runtime_keys, name)]) && alltrue([
      jsondecode(aws_ecs_task_definition.runtime_keys.container_definitions)[0].entryPoint == ["python", "runtime_keys.py"],
      jsondecode(jsondecode(aws_ecs_task_definition.runtime_keys.container_definitions)[0].environment[1].value) == { for name in local.generated_runtime_keys : name => "arn:aws:secretsmanager:ap-southeast-1:123456789012:secret:runtime" },
      jsondecode(aws_iam_role_policy.runtime_keys.policy).Statement[0].Action == ["secretsmanager:DescribeSecret", "secretsmanager:PutSecretValue"],
      length(jsondecode(aws_iam_role_policy.runtime_keys.policy).Statement) == 1,
    ])
    error_message = "A small task makes any missing random key, the NRIC index key among them, on every deploy; it may only describe and write those secrets."
  }
  assert {
    condition     = module.document_queue["client-onboarding-readings"].kms_key_arn == "arn:aws:kms:ap-southeast-1:123456789012:key/main" && module.document_queue["document-readings"].kms_key_arn == null
    error_message = "Onboarding readings carry the NRIC/FIN read from a card, so that queue and its DLQ use the main key."
  }
}

run "failed_sign_ins_come_from_cognitos_log" {
  command = plan
  override_resource {
    target          = aws_kms_key.main
    override_during = plan
    values          = { arn = "arn:aws:kms:ap-southeast-1:123456789012:key/main" }
  }
  override_resource {
    target          = module.sign_in_queue.aws_sqs_queue.main
    override_during = plan
    values = {
      arn = "arn:aws:sqs:ap-southeast-1:123456789012:scrooge-crm-dev-sign-in-events"
      url = "https://sqs.ap-southeast-1.amazonaws.com/123456789012/scrooge-crm-dev-sign-in-events"
    }
  }
  override_resource {
    target          = aws_lambda_function.sign_in_events
    override_during = plan
    values          = { arn = "arn:aws:lambda:ap-southeast-1:123456789012:function:scrooge-crm-dev-sign-in-events" }
  }
  override_resource {
    target          = aws_sqs_queue.sign_in_events_failed
    override_during = plan
    values          = { arn = "arn:aws:sqs:ap-southeast-1:123456789012:scrooge-crm-dev-sign-in-events-failed" }
  }
  assert {
    condition     = module.cognito.threat_protection == { tier = "PLUS", mode = "AUDIT" }
    error_message = "The pool is on the Plus plan with threat protection in audit-only mode, which never blocks a sign-in."
  }
  assert {
    condition = (module.cognito.user_activity_log_group.name == "/aws/vendedlogs/cognito/scrooge-crm-dev/user-activity"
      && length(module.cognito.log_delivery) == 1 && module.cognito.log_delivery[0].event_source == "userAuthEvents"
    && module.cognito.log_delivery[0].log_level == "INFO")
    error_message = "Cognito exports user activity (INFO) to its vendedlogs log group."
  }
  assert {
    condition = (aws_cloudwatch_log_subscription_filter.sign_in_failures.log_group_name == module.cognito.user_activity_log_group.name
      && aws_cloudwatch_log_subscription_filter.sign_in_failures.filter_pattern == "{ $.message.eventType = \"SignIn\" && $.message.eventResponse = \"Fail\" }"
    && aws_cloudwatch_log_subscription_filter.sign_in_failures.destination_arn == "arn:aws:lambda:ap-southeast-1:123456789012:function:scrooge-crm-dev-sign-in-events")
    error_message = "Only failed SignIn events reach the sign-in events Lambda."
  }
  assert {
    condition = (aws_lambda_function.sign_in_events.runtime == "python3.13" && aws_lambda_function.sign_in_events.handler == "sign_in_events.handler.handler"
      && length(aws_lambda_function.sign_in_events.environment[0].variables) == 1
      && aws_lambda_function.sign_in_events.environment[0].variables.QUEUE_URL == "https://sqs.ap-southeast-1.amazonaws.com/123456789012/scrooge-crm-dev-sign-in-events"
      && length(aws_lambda_function.sign_in_events.vpc_config) == 0
      && aws_cloudwatch_log_group.sign_in_events.kms_key_id == "arn:aws:kms:ap-southeast-1:123456789012:key/main"
    && aws_lambda_permission.sign_in_events.principal == "logs.ap-southeast-1.amazonaws.com")
    error_message = "The Lambda runs outside the VPC, is invoked only by CloudWatch Logs and is told only the queue."
  }
  assert {
    condition = jsondecode(aws_iam_role_policy.sign_in_events.policy).Statement == [
      { Effect = "Allow", Action = ["sqs:SendMessage"], Resource = ["arn:aws:sqs:ap-southeast-1:123456789012:scrooge-crm-dev-sign-in-events", "arn:aws:sqs:ap-southeast-1:123456789012:scrooge-crm-dev-sign-in-events-failed"] },
      { Effect = "Allow", Action = ["kms:GenerateDataKey", "kms:Decrypt"], Resource = ["arn:aws:kms:ap-southeast-1:123456789012:key/main"] },
    ]
    error_message = "The Lambda may only send to the sign-in events queue and, through Lambda's on-failure destination, its failed-batch queue."
  }
  assert {
    condition     = module.sign_in_queue.kms_key_arn == "arn:aws:kms:ap-southeast-1:123456789012:key/main" && module.sign_in_queue.dead_letter.name == "scrooge-crm-dev-sign-in-events-dlq" && aws_cloudwatch_metric_alarm.sign_in_events_dead_letter.dimensions.QueueName == "scrooge-crm-dev-sign-in-events-dlq"
    error_message = "The sign-in events queue and its dead-letter queue use the main key, and the DLQ alarms."
  }
  assert {
    condition = (local.service_environment["user-management"].CRM_SIGNIN_EVENTS_QUEUE_URL == "https://sqs.ap-southeast-1.amazonaws.com/123456789012/scrooge-crm-dev-sign-in-events"
      && [for statement in local.service_policy["user-management"] : { action = statement.Action, resource = statement.Resource } if contains(statement.Action, "sqs:ReceiveMessage")] == [
        { action = ["sqs:ReceiveMessage", "sqs:DeleteMessage", "sqs:ChangeMessageVisibility", "sqs:GetQueueAttributes"], resource = ["arn:aws:sqs:ap-southeast-1:123456789012:scrooge-crm-dev-sign-in-events"] }
      ]
    )
    error_message = "User Management may receive from the sign-in events queue, and is told where it is."
  }
  assert {
    condition     = toset(module.cognito.human_client.explicit_auth_flows) == toset(["ALLOW_USER_PASSWORD_AUTH", "ALLOW_USER_SRP_AUTH", "ALLOW_REFRESH_TOKEN_AUTH"]) && !module.cognito.human_client.generate_secret
    error_message = "The staff sign-in client is unchanged."
  }
}

run "alb_reaches_services_over_https" {
  command = plan
  override_resource {
    target          = module.internal_alb.aws_security_group.ingress
    override_during = plan
    values          = { id = "sg-alb" }
  }
  override_resource {
    target          = aws_security_group.application
    override_during = plan
    values          = { id = "sg-app" }
  }
  override_resource {
    target          = module.internal_alb.aws_lb_target_group.service_tls
    override_during = plan
    values          = { arn = "arn:aws:elasticloadbalancing:ap-southeast-1:123456789012:targetgroup/crmt/1" }
  }
  assert {
    condition = (aws_vpc_security_group_ingress_rule.load_balancer_tls.from_port == 8443 && aws_vpc_security_group_ingress_rule.load_balancer_tls.to_port == 8443
      && aws_vpc_security_group_ingress_rule.load_balancer_tls.referenced_security_group_id == "sg-alb" && aws_vpc_security_group_ingress_rule.load_balancer_tls.security_group_id == "sg-app"
      && aws_vpc_security_group_ingress_rule.internal.from_port == 8080 && aws_vpc_security_group_ingress_rule.internal.to_port == 8080
    && aws_vpc_security_group_ingress_rule.internal.referenced_security_group_id == "sg-app")
    error_message = "Only the ALB may reach the services on 8443; Cloud Map callers stay on 8080."
  }
  assert {
    condition = length(module.service) == 4 && alltrue([for service in module.service : service.load_balancers == [
      { target_group_arn = "arn:aws:elasticloadbalancing:ap-southeast-1:123456789012:targetgroup/crmt/1", container_port = 8443 }
    ]])
    error_message = "Each service registers its tasks with its HTTPS group on 8443 only."
  }
}

run "lake_agent_is_reached_over_https" {
  command = plan
  variables {
    enable_lake = true
  }
  override_resource {
    target          = aws_lb_target_group.lake_agent_tls
    override_during = plan
    values          = { arn = "arn:aws:elasticloadbalancing:ap-southeast-1:123456789012:targetgroup/laket/1" }
  }
  assert {
    condition = (aws_lb_target_group.lake_agent_tls["enabled"].protocol == "HTTPS" && aws_lb_target_group.lake_agent_tls["enabled"].port == 8443
      && one(aws_lb_target_group.lake_agent_tls["enabled"].health_check).protocol == "HTTPS"
    && one(aws_lb_target_group.lake_agent_tls["enabled"].health_check).path == "/api/v1/lake/health")
    error_message = "The lake agent has an HTTPS:8443 group with HTTPS health checks on its health path."
  }
  assert {
    condition = ([for item in aws_ecs_service.lake_agent["enabled"].load_balancer : { arn = item.target_group_arn, port = item.container_port }] == [
      { arn = "arn:aws:elasticloadbalancing:ap-southeast-1:123456789012:targetgroup/laket/1", port = 8443 }]
      && [for group in one(one(aws_lb_listener_rule.lake_agent["enabled"].action).forward).target_group : group.arn] == ["arn:aws:elasticloadbalancing:ap-southeast-1:123456789012:targetgroup/laket/1"]
    && aws_lb_listener_rule.lake_agent["enabled"].priority == 45)
    error_message = "The lake agent registers with its HTTPS group only, and its rule forwards there alone."
  }
}

run "ecs_service_maps_8443_and_registers_on_it" {
  command = plan
  module {
    source = "../../modules/ecs-service"
  }
  variables {
    name_prefix                  = "crm-test"
    service_name                 = "client-management"
    task_policy_json             = "{\"Version\":\"2012-10-17\",\"Statement\":[]}"
    trust_policy_json            = "{\"Version\":\"2012-10-17\",\"Statement\":[]}"
    execution_role_arn           = "arn:aws:iam::123456789012:role/execution"
    namespace_id                 = "ns-1"
    cluster                      = { id = "arn:aws:ecs:ap-southeast-1:123456789012:cluster/test", name = "test" }
    subnet_ids                   = ["subnet-1"]
    security_group_ids           = ["sg-app"]
    target_group_arn             = "arn:aws:elasticloadbalancing:ap-southeast-1:123456789012:targetgroup/tls/1"
    request_count_resource_label = "app/internal/1/targetgroup/tls/1"
    start_services               = false
    image                        = "example/image:tag"
    environment                  = { SERVER_PORT = "8080" }
    secrets                      = []
    log_group_name               = "/ecs/test"
    aws_region                   = "ap-southeast-1"
  }
  assert {
    condition = (jsondecode(output.container_definitions)[0].portMappings == [{ containerPort = 8080, protocol = "tcp" }, { containerPort = 8443, protocol = "tcp" }]
    && contains(jsondecode(output.container_definitions)[0].environment, { name = "CRM_ALB_TLS_PORT", value = "8443" }))
    error_message = "Each service maps 8080 and 8443 and is told to listen for the ALB on 8443."
  }
  assert {
    condition = output.load_balancers == [
      { target_group_arn = "arn:aws:elasticloadbalancing:ap-southeast-1:123456789012:targetgroup/tls/1", container_port = 8443 },
    ]
    error_message = "The service registers its tasks with the HTTPS group on 8443 only; 8080 stays for Cloud Map callers."
  }
}
