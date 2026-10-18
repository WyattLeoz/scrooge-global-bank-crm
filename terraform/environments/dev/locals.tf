locals {
  name = "${var.project_name}-dev"
  tags = {
    Project = var.project_name, Environment = "dev", ManagedBy = "Terraform"
  }

  boundaries = toset(["user-management", "client-management", "meeting-copilot", "document-verification", "client-request-case-management", "engagement-outreach"])
  implemented = {
    user-management = {
      database = "user_management", schema = "user_management"
    }

    client-management = {
      database = "client_management", schema = "client_management"
    }

    meeting-copilot = {
      database = "meeting_copilot", schema = "public"
    }

    document-verification = {
      database = "document_verification", schema = "public"
    }

    client-request-case-management = {
      database = "client_request_case_management", schema = "client_request"
    }

  }

  active = {
    for name, config in local.implemented : name => config if(name != "meeting-copilot" || var.enable_copilot) && (name != "document-verification" || var.enable_document_service)
  }

  staff_secret_arn = try(one(data.aws_secretsmanager_secrets.staff.arns), null)

  issuer         = "https://cognito-idp.${var.aws_region}.amazonaws.com/${module.cognito.user_pool_id}"
  token_endpoint = "https://${module.cognito.domain}.auth.${var.aws_region}.amazoncognito.com/oauth2/token"
  machine_scopes = {
    client-service      = ["user-management/authorization.check", "user-management/audit-events.write", "user-management/audit-events.read"]
    copilot-service     = ["client-management/internal.access", "client-management/clients.read"]
    account-service     = ["user-management/authorization.check", "user-management/audit-events.write"]
    transaction-service = ["user-management/authorization.check", "client-management/internal.access"]
  }

}
