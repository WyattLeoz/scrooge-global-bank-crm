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

  staff_secret_arn = try(one(data.aws_secretsmanager_secrets.staff.arns), null)

  issuer         = "https://cognito-idp.${var.aws_region}.amazonaws.com/${module.cognito.user_pool_id}"
  token_endpoint = "https://${module.cognito.domain}.auth.${var.aws_region}.amazoncognito.com/oauth2/token"
  machine_scopes = {
    outreach-service    = ["user-management/authorization.check", "user-management/audit-events.write", "client-management/internal.access", "client-management/outreach-facts.read"]
    client-service      = ["user-management/authorization.check", "user-management/audit-events.write", "user-management/audit-events.read"]
    account-service     = ["user-management/authorization.check", "user-management/audit-events.write"]
    transaction-service = ["user-management/authorization.check", "client-management/internal.access"]
  }

}
