locals {
  routes = {
    document-verification = {
      priority = 10, paths = ["/api/v1/clients/*/document-analyses", "/api/v1/clients/*/document-analyses/*"]
    }

    user-management = {
      priority = 20, paths = ["/api/v1/users", "/api/v1/users/*", "/api/v1/audit-events*"]
    }

    client-management = {
      priority = 30, paths = ["/api/v1/clients", "/api/v1/clients/*"]
    }

    meeting-copilot = {
      priority = 40, paths = ["/api/v1/meetings*", "/api/v1/documents/*", "/api/v1/connectors*"]
    }

    client-request-case-management = {
      priority = 50, paths = ["/api/v1/cases", "/api/v1/cases/*", "/api/v1/mailbox", "/api/v1/mailbox/*"]
    }

  }

}

locals {
  service_policy = {
    user-management = [
      {
        Effect = "Allow", Action = ["dynamodb:GetItem", "dynamodb:PutItem", "dynamodb:Query"], Resource = [aws_dynamodb_table.audit.arn, "${aws_dynamodb_table.audit.arn}/index/*"]
      },

      {
        Effect = "Allow", Action = ["cognito-idp:AdminCreateUser", "cognito-idp:AdminDeleteUser", "cognito-idp:AdminDisableUser", "cognito-idp:AdminEnableUser", "cognito-idp:AdminGetUser", "cognito-idp:AdminSetUserPassword", "cognito-idp:AdminUpdateUserAttributes", "cognito-idp:AdminSetUserMFAPreference", "cognito-idp:AdminUserGlobalSignOut", "cognito-idp:AdminResetUserPassword", "cognito-idp:AdminDeleteSoftwareToken"], Resource = [module.cognito.user_pool_arn]
      },

      {
        Effect = "Allow", Action = ["secretsmanager:GetSecretValue"], Resource = compact([aws_secretsmanager_secret.runtime["verification"].arn, data.aws_secretsmanager_secret.operator["root-email"].arn, local.staff_secret_arn])
      },

      {
        Effect = "Allow", Action = ["ses:SendEmail"], Resource = ["arn:aws:ses:${var.aws_region}:${data.aws_caller_identity.current.account_id}:identity/*"]
      }

    ]
    client-management = [
      {
        Effect = "Allow", Action = ["ses:SendEmail"], Resource = ["arn:aws:ses:${var.aws_region}:${data.aws_caller_identity.current.account_id}:identity/*"]
      },

      {
        # Business events (client and account changes) go to dev's own bus only.
        Effect = "Allow", Action = ["events:PutEvents"], Resource = [aws_cloudwatch_event_bus.main.arn]
      }

    ]
    meeting-copilot = [
      {
        Effect = "Allow", Action = ["s3:GetObject", "s3:PutObject"], Resource = ["${aws_s3_bucket.private["documents"].arn}/copilot/*"]
      }

    ]
    client-request-case-management = [
      {
        # Request classification through the Converse API; the model is configuration.
        Effect = "Allow", Action = ["bedrock:InvokeModel"], Resource = ["arn:aws:bedrock:*::foundation-model/*", "arn:aws:bedrock:${var.aws_region}:${data.aws_caller_identity.current.account_id}:inference-profile/*"]
      },

      {
        # Reads the text in client attachments, sent as bytes. Textract has no resource ARNs.
        Effect = "Allow", Action = ["textract:DetectDocumentText"], Resource = ["*"]
      }

    ]
    document-verification = [
      {
        Effect = "Allow", Action = ["s3:GetObject", "s3:PutObject", "s3:GetObjectVersion"], Resource = ["${aws_s3_bucket.private["documents"].arn}/*"]
      },

      {
        Effect = "Allow", Action = ["textract:DetectDocumentText", "textract:AnalyzeDocument", "textract:StartDocumentAnalysis", "textract:GetDocumentAnalysis"], Resource = ["*"]
      },

      {
        Effect = "Allow", Action = ["sagemaker:InvokeEndpoint"], Resource = ["arn:aws:sagemaker:${var.aws_region}:${data.aws_caller_identity.current.account_id}:endpoint/${local.name}-document-model"]
      }

    ]
  }

  common_environment = {
    AWS_REGION = var.aws_region, SPRING_FLYWAY_ENABLED = "false", SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE = "5", SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE = "0", DB_POOL_MAX = "5", DB_POOL_MIN = "0", CRM_DB_POOL_MAX = "5", CRM_DB_POOL_MIN = "0"
  }

  service_environment = {
    user-management = merge(local.staff_secret_arn == null ? {} : { STAFF_SEED_SECRET_ID = local.staff_secret_arn }, {
      DB_URL = "jdbc:postgresql://${module.aurora.endpoint}:5432/user_management?sslmode=require"
      # The service's 250 ms pool wait cannot open a first TLS + SCRAM connection to
      # a minimum-capacity Aurora, so startup schema validation failed. Allow 3 s to
      # open one and keep two warm so requests reuse them; callers' 250 ms
      # fail-closed timeout on User Management is unchanged.
      # One word, not CONNECTION_TIMEOUT: that also binds a nested "connection", and
      # reading it calls getConnection(), which seals the pool before schema is set.
      SPRING_DATASOURCE_HIKARI_CONNECTIONTIMEOUT = "3000"
      # Both names: the shared SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE=0 otherwise wins.
      DB_POOL_MIN                           = "2"
      SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE = "2"
      AUDIT_TABLE_NAME                      = aws_dynamodb_table.audit.name
      COGNITO_ISSUER_URI                    = local.issuer
      COGNITO_USER_POOL_ID                  = module.cognito.user_pool_id
      COGNITO_HUMAN_CLIENT_ID               = module.cognito.human_client.id
      COGNITO_CLIENT_SERVICE_CLIENT_ID      = module.cognito.machine_client_ids["client-service"]
      COGNITO_ACCOUNT_SERVICE_CLIENT_ID     = module.cognito.machine_client_ids["account-service"]
      COGNITO_TRANSACTION_SERVICE_CLIENT_ID = module.cognito.machine_client_ids["transaction-service"]
      LEGAL_ENTITY_ID                       = "sg"
      VERIFICATION_SECRET_ID                = aws_secretsmanager_secret.runtime["verification"].arn
      ROOT_BOOTSTRAP_EMAIL_SECRET_ID        = data.aws_secretsmanager_secret.operator["root-email"].arn
      IDENTITY_DISPATCHER_ENABLED           = "true"
      AUDIT_DISPATCHER_ENABLED              = "true"
      NOTIFICATION_DISPATCHER_ENABLED       = "true"
    })

    client-management = {
      SPRING_PROFILES_ACTIVE         = "aws"
      DB_URL                         = "jdbc:postgresql://${module.aurora.endpoint}:5432/client_management?sslmode=require"
      CRM_CRYPTO_KEY_ID              = "dev-v1"
      CRM_COGNITO_ISSUER_URI         = local.issuer
      CRM_COGNITO_JWK_SET_URI        = "${local.issuer}/.well-known/jwks.json"
      CRM_COGNITO_ALLOWED_CLIENT_IDS = join(",", [module.cognito.human_client.id, module.cognito.machine_client_ids["copilot-service"], module.cognito.machine_client_ids["transaction-service"]])
      CRM_USER_MANAGEMENT_BASE_URL   = "http://user-management.crm.local:8080"
      CRM_LEGAL_ENTITY_ID            = "sg"
      CRM_USER_MANAGEMENT_CLIENT_ID  = module.cognito.machine_client_ids["client-service"]
      CRM_COGNITO_TOKEN_URI          = local.token_endpoint
      CRM_EMAIL_DISPATCHER_ENABLED   = "false"
      CRM_SES_REGION                 = var.aws_region
      # Required at startup even while transaction import is off: the import service is always built.
      # The service defaults to the bare names of the former Account service; dev tokens carry the
      # client-management resource server's scopes, as the frontend's hosted sign-in requests them.
      CRM_COGNITO_SCOPE_ACCOUNTS_READ  = "client-management/accounts.read"
      CRM_COGNITO_SCOPE_ACCOUNTS_WRITE = "client-management/accounts.write"
      CRM_CORE_BANKING_BASE_URL        = var.core_banking_base_url
      CRM_EVENTBRIDGE_BUS_NAME         = aws_cloudwatch_event_bus.main.name
    }

    meeting-copilot = {
      CRM_DB_URL                             = "jdbc:postgresql://${module.aurora.endpoint}:5432/meeting_copilot?sslmode=require"
      CRM_COPILOT_COGNITO_ISSUER_URI         = local.issuer
      CRM_COPILOT_COGNITO_JWK_SET_URI        = "${local.issuer}/.well-known/jwks.json"
      CRM_COPILOT_COGNITO_ALLOWED_CLIENT_IDS = module.cognito.human_client.id
      CRM_CLIENT_MANAGEMENT_BASE_URL         = "http://client-management.crm.local:8080"
      CRM_ACCOUNT_MANAGEMENT_BASE_URL        = "http://account-management-unavailable.crm.local:8080"
      CRM_COPILOT_OAUTH_REDIRECT_BASE_URL    = "https://${module.api_edge.domain_name}"
      CRM_COPILOT_FRONTEND_BASE_URL          = "https://${module.api_edge.domain_name}"
      # Staff read guard: every request asks User Management for the caller's current role.
      USER_MANAGEMENT_URL = "http://user-management.crm.local:8080"
    }

    client-request-case-management = {
      SERVER_PORT = "8080"
      # Staff read guard: every request asks User Management for the caller's current role. Unset, it
      # defaulted to localhost and refused every signed-in request as "could not be authorized".
      USER_MANAGEMENT_URL            = "http://user-management.crm.local:8080"
      SPRING_DATASOURCE_URL          = "jdbc:postgresql://${module.aurora.endpoint}:5432/client_request_case_management?sslmode=require"
      CRM_COGNITO_ISSUER_URI         = local.issuer
      CRM_CLIENT_MANAGEMENT_BASE_URL = "http://client-management.crm.local:8080"
      # Google must list {this}/api/v1/mailbox/callback as a redirect URI. The
      # CloudFront name changes when dev is recreated, so re-register it then.
      CRM_GMAIL_REDIRECT_BASE_URL = "https://${module.api_edge.domain_name}"
      CRM_GMAIL_FRONTEND_BASE_URL = "https://${module.api_edge.domain_name}"
      CRM_GMAIL_CREDENTIAL_KEY_ID = "dev-v1"
      CRM_CLASSIFICATION_PROVIDER = var.case_classification_model_id == "" ? "keywords" : "bedrock"
      CRM_CLASSIFICATION_MODEL_ID = var.case_classification_model_id
      CRM_CLASSIFICATION_REGION   = var.aws_region
      CRM_DOCUMENTS_PROVIDER      = "textract"
      CRM_DOCUMENTS_REGION        = var.aws_region
    }

    document-verification = {
      DOCUMENT_DB_URL                     = "jdbc:postgresql://${module.aurora.endpoint}:5432/document_verification?sslmode=require"
      DOCUMENT_BUCKET                     = aws_s3_bucket.private["documents"].id
      DOCUMENT_MODEL_ENDPOINT             = "${local.name}-document-model"
      DOCUMENT_EXPECTED_MODEL_VERSION     = var.document_model_version
      DOCUMENT_EXPECTED_CHECKPOINT_SHA256 = var.document_checkpoint_sha256
      DOCUMENT_JWT_ISSUER                 = local.issuer
      DOCUMENT_JWT_CLIENT_IDS             = module.cognito.human_client.id
      USER_MANAGEMENT_BASE_URL            = "http://user-management.crm.local:8080"
      USER_MANAGEMENT_TOKEN_URL           = local.token_endpoint
      USER_MANAGEMENT_CLIENT_ID           = module.cognito.machine_client_ids["transaction-service"]
      USER_MANAGEMENT_SCOPE               = "user-management/authorization.check"
      CLIENT_MANAGEMENT_BASE_URL          = "http://client-management.crm.local:8080"
      CLIENT_MANAGEMENT_TOKEN_URL         = local.token_endpoint
      CLIENT_MANAGEMENT_CLIENT_ID         = module.cognito.machine_client_ids["transaction-service"]
      CLIENT_MANAGEMENT_SCOPE             = "client-management/internal.access"
    }

  }

  database_environment = {
    user-management = {
      username = "DB_USERNAME", password = "DB_PASSWORD"
    }

    client-management = {
      username = "DB_USERNAME", password = "DB_PASSWORD"
    }

    meeting-copilot = {
      username = "CRM_DB_USERNAME", password = "CRM_DB_PASSWORD"
    }

    document-verification = {
      username = "DOCUMENT_DB_USER", password = "DOCUMENT_DB_PASSWORD"
    }

    client-request-case-management = {
      username = "SPRING_DATASOURCE_USERNAME", password = "SPRING_DATASOURCE_PASSWORD"
    }

  }

  extra_secrets = {
    user-management = {
      NOTIFICATION_SENDER_ADDRESS = data.aws_secretsmanager_secret.operator["sender-address"].arn
    }

    client-management = {
      CRM_CRYPTO_SECRET_KEY             = aws_secretsmanager_secret.runtime["client-crypto"].arn
      CRM_USER_MANAGEMENT_CLIENT_SECRET = "${aws_secretsmanager_secret.runtime["client-machine"].arn}:client_secret::"
    }

    meeting-copilot = var.enable_copilot ? {
      CRM_COPILOT_CREDENTIAL_ENCRYPTION_KEY = aws_secretsmanager_secret.runtime["copilot-crypto"].arn
      CRM_COPILOT_AI_API_KEY                = "${data.aws_secretsmanager_secret.operator["copilot"].arn}:api_key::"
      CRM_COPILOT_GOOGLE_CLIENT_ID          = "${data.aws_secretsmanager_secret.operator["copilot"].arn}:google_client_id::"
      CRM_COPILOT_GOOGLE_CLIENT_SECRET      = "${data.aws_secretsmanager_secret.operator["copilot"].arn}:google_client_secret::"
    } : {}

    client-request-case-management = merge({
      CRM_GMAIL_CREDENTIAL_ENCRYPTION_KEY = aws_secretsmanager_secret.runtime["case-crypto"].arn
      }, var.enable_case_gmail ? {
      CRM_GMAIL_GOOGLE_CLIENT_ID     = "${data.aws_secretsmanager_secret.operator["gmail"].arn}:google_client_id::"
      CRM_GMAIL_GOOGLE_CLIENT_SECRET = "${data.aws_secretsmanager_secret.operator["gmail"].arn}:google_client_secret::"
    } : {})

    document-verification = {
      USER_MANAGEMENT_CLIENT_SECRET   = "${aws_secretsmanager_secret.runtime["document-machine"].arn}:client_secret::"
      CLIENT_MANAGEMENT_CLIENT_SECRET = "${aws_secretsmanager_secret.runtime["document-machine"].arn}:client_secret::"
    }

  }

}
