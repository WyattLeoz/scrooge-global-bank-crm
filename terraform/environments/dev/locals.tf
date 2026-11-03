locals {
  name = "${var.project_name}-dev"
  tags = {
    Project = var.project_name, Environment = "dev", ManagedBy = "Terraform"
  }

  # Each gets its own database, logins and secrets from the setup task. Vexa (notetaker.tf) is not a
  # CRM service but takes a database the same way.
  boundaries = toset(concat(["user-management", "client-management", "client-request-case-management", "engagement-outreach"], var.enable_notetaker ? ["vexa"] : []))
  implemented = {
    engagement-outreach = {
      database = "engagement_outreach", schema = "engagement_outreach"
    }
    user-management = {
      database = "user_management", schema = "user_management"
    }

    client-management = {
      database = "client_management", schema = "client_management"
    }

    client-request-case-management = {
      database = "client_request_case_management", schema = "client_request"
    }

  }

  active = local.implemented

  # Every database connection checks Aurora's certificate against the RDS CA bundle each image
  # carries, so a connection cannot be redirected to an impostor. Aurora 17 already refuses
  # unencrypted connections (rds.force_ssl defaults to 1 from version 17).
  # With enable_interface_endpoints, image pulls, secrets, logs, queues and token exchanges skip NAT too.
  optional_interface_endpoints = ["ecr.api", "ecr.dkr", "secretsmanager", "logs", "sqs", "sts"]

  # The transaction page cache: Client Management reads and fills it, the importer clears it after each run.
  # Empty while paused (no Valkey), which turns the cache off.
  valkey_environment = {
    CRM_VALKEY_HOST = try(module.valkey[0].primary_endpoint, "")
    CRM_VALKEY_TLS  = "true"
  }

  database_ca_bundle = "/etc/ssl/certs/rds-ap-southeast-1-bundle.pem"
  jdbc_tls           = "sslmode=verify-full&sslrootcert=${local.database_ca_bundle}"

  staff_secret_arn = try(one(data.aws_secretsmanager_secrets.staff.arns), null)

  issuer         = "https://cognito-idp.${var.aws_region}.amazonaws.com/${module.cognito.user_pool_id}"
  token_endpoint = "https://${module.cognito.domain}.auth.${var.aws_region}.amazoncognito.com/oauth2/token"
  machine_scopes = {
    outreach-service    = ["user-management/authorization.check", "user-management/audit-events.write", "client-management/internal.access"]
    client-service      = ["user-management/authorization.check", "user-management/audit-events.write", "user-management/audit-events.read"]
    account-service     = ["user-management/authorization.check", "user-management/audit-events.write"]
    transaction-service = ["user-management/authorization.check", "client-management/internal.access"]
    # Smart Case Desk and the Ask the Lake agent only ask User Management whether a signed-in user may act.
    case-service = ["user-management/authorization.check"]
    lake-agent   = ["user-management/authorization.check"]
  }
  # Machine client secrets Terraform stores itself, so a Deploy that adds a client starts its tasks with
  # the secret in place. Start's setup task (database-jobs.tf) writes the older ones.
  terraform_machine_secrets = { case-machine = "case-service", lake-machine = "lake-agent" }

}
