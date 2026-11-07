locals {
  additional_routes = {
    client-accounts = {
      service = "client-management", priority = 31, paths = ["/api/v1/accounts", "/api/v1/accounts/*"]
    }
    client-transactions = {
      service = "client-management", priority = 32, paths = ["/api/v1/transactions", "/api/v1/transactions/*"]
    }
    public-onboarding = {
      service = "client-management", priority = 33, paths = ["/api/v1/public/onboarding", "/api/v1/public/onboarding/*"]
    }
    # Admin reads: an audit event's before and after values, and transaction import runs.
    client-admin-reads = {
      service = "client-management", priority = 34, paths = ["/api/v1/audit-records/*", "/api/v1/import-runs", "/api/v1/import-runs/*"]
    }
  }

  routes = {
    # Outreach also serves the Follow-ups board it merges from Client Management and the case service.
    engagement-outreach = {
      priority = 40, paths = ["/api/v1/outreach", "/api/v1/outreach/*", "/api/v1/follow-ups"]
    }
    # The two password reset routes are anonymous: staff use them before they can sign in.
    # Five values is the most one listener rule can match.
    user-management = {
      priority = 20, paths = ["/api/v1/users", "/api/v1/users/*", "/api/v1/audit-events*",
      "/api/v1/password-reset-requests", "/api/v1/password-reset-completions"]
    }

    # Client handover: the owner list and reassignments.
    client-management = {
      priority = 30, paths = ["/api/v1/clients", "/api/v1/clients/*", "/api/v1/client-reassignments", "/api/v1/client-reassignments/*"]
    }

    client-request-case-management = {
      priority = 50, paths = ["/api/v1/cases", "/api/v1/cases/*", "/api/v1/mailbox", "/api/v1/mailbox/*"]
    }

  }

}

locals {
  service_policy = {
    engagement-outreach = [
      {
        Effect   = "Allow"
        Action   = ["events:PutEvents"]
        Resource = [aws_cloudwatch_event_bus.main.arn]
        Condition = {
          StringEquals = {
            "events:source"      = "crm.engagement-outreach"
            "events:detail-type" = "CRM Audit Event"
          }
        }
      }
    ]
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
      },

      {
        # Failed sign-ins to audit; the queue uses the main key, which every service task may use.
        Effect   = "Allow", Action = ["sqs:ReceiveMessage", "sqs:DeleteMessage", "sqs:ChangeMessageVisibility", "sqs:GetQueueAttributes"],
        Resource = [module.sign_in_queue.queue.arn]
      },

      {
        Effect   = "Allow"
        Action   = ["events:PutEvents"]
        Resource = [aws_cloudwatch_event_bus.main.arn]
        Condition = {
          StringEquals = {
            "events:source" = [
              "crm.user-management",
              "crm.client-management",
              "crm.engagement-outreach",
            ]
            "events:detail-type" = "CRM Audit Event"
          }
        }
      }

    ]
    client-management = [
      {
        Effect = "Allow", Action = ["ses:SendEmail"], Resource = ["arn:aws:ses:${var.aws_region}:${data.aws_caller_identity.current.account_id}:identity/*"]
      },

      {
        # Business events (client and account changes) go to dev's own bus only.
        Effect   = "Allow"
        Action   = ["events:PutEvents"]
        Resource = [aws_cloudwatch_event_bus.main.arn]
        Condition = {
          StringEquals = {
            "events:source" = "crm.client-management"
          }
        }
      },

      {
        # Onboarding documents stored and retrieved by client management.
        Effect = "Allow", Action = ["s3:PutObject", "s3:GetObject"], Resource = ["${aws_s3_bucket.documents.arn}/onboarding/*"]
      },

      {
        Effect = "Allow", Action = ["s3:ListBucket"], Resource = [aws_s3_bucket.documents.arn]
      },

      {
        Effect = "Allow", Action = ["sqs:SendMessage"], Resource = [module.document_queue["document-reads"].queue.arn]
      },

      {
        Effect   = "Allow", Action = ["sqs:ReceiveMessage", "sqs:DeleteMessage", "sqs:ChangeMessageVisibility", "sqs:GetQueueAttributes"],
        Resource = [module.document_queue["client-onboarding-readings"].queue.arn]
      }

    ]
    client-request-case-management = [
      {
        # Classification, Draft reply and the new name a name-change email asks for, through the Converse API.
        Effect = "Allow", Action = ["bedrock:InvokeModel"], Resource = ["arn:aws:bedrock:*::foundation-model/*", "arn:aws:bedrock:${var.aws_region}:${data.aws_caller_identity.current.account_id}:inference-profile/*"]
      },
      {
        # Client memory: signs short-lived Amazon Transcribe streaming addresses that the Agent's browser opens itself.
        # Transcribe streaming has no resource-level permissions, so the resource is "*".
        Effect = "Allow", Action = ["transcribe:StartStreamTranscriptionWebSocket"], Resource = ["*"]
      },
      {
        # Attachments it stores and agents download; documents are encrypted with the main key (granted below).
        Effect = "Allow", Action = ["s3:PutObject", "s3:GetObject"], Resource = ["${aws_s3_bucket.documents.arn}/${local.document_read_prefix}*"]
      },
      {
        # So a file no longer stored is a 404 it can fall back from, not a 403.
        Effect = "Allow", Action = ["s3:ListBucket"], Resource = [aws_s3_bucket.documents.arn]
      },
      {
        Effect = "Allow", Action = ["sqs:SendMessage"], Resource = [module.document_queue["document-reads"].queue.arn]
      },
      {
        Effect   = "Allow", Action = ["sqs:ReceiveMessage", "sqs:DeleteMessage", "sqs:ChangeMessageVisibility", "sqs:GetQueueAttributes"],
        Resource = [module.document_queue["document-readings"].queue.arn]
      },
      {
        Effect   = "Allow"
        Action   = ["events:PutEvents"]
        Resource = [aws_cloudwatch_event_bus.main.arn]
        Condition = {
          StringEquals = {
            "events:source"      = "crm.client-request-case-management"
            "events:detail-type" = "CRM Audit Event"
          }
        }
      }

    ]
  }

  common_environment = {
    AWS_REGION = var.aws_region, SPRING_FLYWAY_ENABLED = "false", SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE = "5", SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE = "0", DB_POOL_MAX = "5", DB_POOL_MIN = "0", CRM_DB_POOL_MAX = "5", CRM_DB_POOL_MIN = "0"
  }

  # Isolated authorization-burst experiment; retain the five-connection default elsewhere.
  user_management_db_pool_size = "20"

  # Client Management under a 100-Agent burst: its writer pool, and the reader pool sized from it, ran out
  # at five connections each. Two tasks with two pools of 20 open at most 80 of each Aurora instance's
  # roughly 900 (4 ACU maximum); 5 stay idle so a burst does not wait to open them all.
  client_management_db_pool = { max = "20", min = "5" }

  # Fargate task size by service; the rest keep the module's 0.5 vCPU and 1 GiB. Client Management does
  # TLS, token validation and the User Management check for every request, and half a vCPU could not do
  # that for 50 requests arriving at once on a task. With Client Management answering, User Management
  # took the whole burst on half a vCPU: checks whose SQL takes under 1 ms spent up to 999 ms in their
  # transaction, so it gets the same size.
  service_task_size = {
    client-management = { cpu = 1024, memory = 2048 }
    user-management   = { cpu = 1024, memory = 2048 }
  }

  service_environment = {
    engagement-outreach = {
      CRM_OUTREACH_MODE                              = "integrated"
      CRM_OUTREACH_AUDIT_EVENTBRIDGE_ENABLED         = "true"
      CRM_AUDIT_EVENT_BUS_NAME                       = aws_cloudwatch_event_bus.main.name
      CRM_OUTREACH_DB_URL                            = "jdbc:postgresql://${module.aurora.endpoint}:5432/engagement_outreach?${local.jdbc_tls}&currentSchema=engagement_outreach"
      SPRING_JPA_PROPERTIES_HIBERNATE_DEFAULT_SCHEMA = "engagement_outreach"
      SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE          = "3"
      SPRING_DATASOURCE_HIKARI_CONNECTIONTIMEOUT     = "3000"
      CRM_OUTREACH_COGNITO_ISSUER_URI                = local.issuer
      CRM_OUTREACH_COGNITO_JWK_SET_URI               = "${local.issuer}/.well-known/jwks.json"
      CRM_OUTREACH_COGNITO_ALLOWED_CLIENT_IDS        = module.cognito.human_client.id
      CRM_OUTREACH_MACHINE_CLIENT_ID                 = module.cognito.machine_client_ids["outreach-service"]
      CRM_OUTREACH_MACHINE_TOKEN_URI                 = local.token_endpoint
      CRM_OUTREACH_USER_MANAGEMENT_BASE_URL          = "http://user-management.crm.local:8080"
      CRM_OUTREACH_CLIENT_MANAGEMENT_BASE_URL        = "http://client-management.crm.local:8080"
      CRM_OUTREACH_CASE_MANAGEMENT_BASE_URL          = "http://client-request-case-management.crm.local:8080"
      CRM_OUTREACH_ALLOWED_PRIVATE_HTTP_ORIGINS      = "http://user-management.crm.local:8080,http://client-management.crm.local:8080,http://client-request-case-management.crm.local:8080"
      CRM_OUTREACH_LEGAL_ENTITY_ID                   = var.legal_entity_id
      CRM_OUTREACH_AUDIT_KEY_ID                      = "dev-v1"
      CRM_OUTREACH_DEMO_SEED                         = "false"
      # GDPR erasure: client.erased from Client Management (client-erasure.tf).
      CRM_CLIENT_ERASURE_QUEUE_URL = module.client_erasure_queue["outreach"].queue.url
    }
    user-management = merge(local.staff_secret_arn == null ? {} : { STAFF_SEED_SECRET_ID = local.staff_secret_arn }, {
      DB_URL = "jdbc:postgresql://${module.aurora.endpoint}:5432/user_management?${local.jdbc_tls}"
      # Evaluation accounts that may be activated without an authenticator app (variables.tf).
      TOTP_EXEMPT_EMAILS = var.totp_exempt_emails
      # The service's 250 ms pool wait cannot open a first TLS + SCRAM connection to
      # a minimum-capacity Aurora, so startup schema validation failed. Allow 3 s to
      # open one; callers' 250 ms fail-closed timeout on User Management is unchanged.
      # One word, not CONNECTION_TIMEOUT: that also binds a nested "connection", and
      # reading it calls getConnection(), which seals the pool before schema is set.
      SPRING_DATASOURCE_HIKARI_CONNECTIONTIMEOUT = "3000"
      # Test whether a larger warm pool reduces authorization waits under a burst.
      # Override both aliases: shared SPRING_DATASOURCE_HIKARI_* values otherwise win.
      # Keep minimum equal to maximum so the test does not include opening connections.
      DB_POOL_MAX                                = local.user_management_db_pool_size
      SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE = local.user_management_db_pool_size
      DB_POOL_MIN                                = local.user_management_db_pool_size
      SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE      = local.user_management_db_pool_size
      AUDIT_TABLE_NAME                           = aws_dynamodb_table.audit.name
      CRM_AUDIT_EVENT_BUS_NAME                   = aws_cloudwatch_event_bus.main.name
      CRM_AUDIT_EVENT_BUS_REGION                 = var.aws_region
      COGNITO_ISSUER_URI                         = local.issuer
      COGNITO_USER_POOL_ID                       = module.cognito.user_pool_id
      COGNITO_HUMAN_CLIENT_ID                    = module.cognito.human_client.id
      COGNITO_CLIENT_SERVICE_CLIENT_ID           = module.cognito.machine_client_ids["client-service"]
      COGNITO_ACCOUNT_SERVICE_CLIENT_ID          = module.cognito.machine_client_ids["account-service"]
      COGNITO_TRANSACTION_SERVICE_CLIENT_ID      = module.cognito.machine_client_ids["transaction-service"]
      COGNITO_OUTREACH_SERVICE_CLIENT_ID         = module.cognito.machine_client_ids["outreach-service"]
      COGNITO_CASE_SERVICE_CLIENT_ID             = module.cognito.machine_client_ids["case-service"]
      COGNITO_LAKE_AGENT_CLIENT_ID               = module.cognito.machine_client_ids["lake-agent"]
      LEGAL_ENTITY_ID                            = var.legal_entity_id
      VERIFICATION_SECRET_ID                     = aws_secretsmanager_secret.runtime["verification"].arn
      ROOT_BOOTSTRAP_EMAIL_SECRET_ID             = data.aws_secretsmanager_secret.operator["root-email"].arn
      IDENTITY_DISPATCHER_ENABLED                = "true"
      AUDIT_DISPATCHER_ENABLED                   = "true"
      NOTIFICATION_DISPATCHER_ENABLED            = "true"
      # Failed sign-ins from Cognito's sign-in log (sign-in-events.tf), audited as LOGIN_FAILED.
      CRM_SIGNIN_EVENTS_QUEUE_URL = module.sign_in_queue.queue.url
    })

    client-management = merge(local.valkey_environment, {
      SPRING_PROFILES_ACTIVE               = "aws"
      CRM_CLIENT_AUDIT_EVENTBRIDGE_ENABLED = "true"
      DB_URL                               = "jdbc:postgresql://${module.aurora.endpoint}:5432/client_management?${local.jdbc_tls}"
      # Transaction lists and client search read here (eventually consistent); everything else uses DB_URL.
      DB_READER_URL                  = "jdbc:postgresql://${module.aurora.reader_endpoint}:5432/client_management?${local.jdbc_tls}"
      CRM_CRYPTO_KEY_ID              = "dev-v1"
      CRM_COGNITO_ISSUER_URI         = local.issuer
      CRM_COGNITO_JWK_SET_URI        = "${local.issuer}/.well-known/jwks.json"
      CRM_COGNITO_ALLOWED_CLIENT_IDS = module.cognito.human_client.id
      CRM_COGNITO_OUTREACH_CLIENT_ID = module.cognito.machine_client_ids["outreach-service"]
      CRM_USER_MANAGEMENT_BASE_URL   = "http://user-management.crm.local:8080"
      # Up to 5 s is accepted (UserManagementProperties). At 250 ms a 100-Agent burst timed out 144
      # checks within two seconds, which opened the breaker and refused 1,011 more; User Management
      # itself answered all but two within 250 ms, so the time went before the check reached it.
      CRM_USER_MANAGEMENT_TIMEOUT = "1s"
      # Both aliases, as for User Management: the shared SPRING_DATASOURCE_HIKARI_* values otherwise win.
      DB_POOL_MAX                                = local.client_management_db_pool.max
      SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE = local.client_management_db_pool.max
      DB_POOL_MIN                                = local.client_management_db_pool.min
      SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE      = local.client_management_db_pool.min
      CRM_LEGAL_ENTITY_ID                        = var.legal_entity_id
      CRM_USER_MANAGEMENT_CLIENT_ID              = module.cognito.machine_client_ids["client-service"]
      CRM_COGNITO_TOKEN_URI                      = local.token_endpoint
      CRM_EMAIL_DISPATCHER_ENABLED               = "false"
      CRM_SES_REGION                             = var.aws_region
      # The service defaults to the bare names of the former Account service; dev tokens carry the
      # client-management resource server's scopes, as the frontend's hosted sign-in requests them.
      CRM_COGNITO_SCOPE_ACCOUNTS_READ   = "client-management/accounts.read"
      CRM_COGNITO_SCOPE_ACCOUNTS_WRITE  = "client-management/accounts.write"
      CRM_EVENTBRIDGE_BUS_NAME          = aws_cloudwatch_event_bus.main.name
      CRM_ONBOARDING_PROVIDER           = "aws"
      CRM_ONBOARDING_REGION             = var.aws_region
      CRM_ONBOARDING_PORTAL_URL         = "${local.website_url}/onboard/verify"
      CRM_ONBOARDING_BUCKET             = aws_s3_bucket.documents.bucket
      CRM_ONBOARDING_READS_QUEUE_URL    = module.document_queue["document-reads"].queue.url
      CRM_ONBOARDING_READINGS_QUEUE_URL = module.document_queue["client-onboarding-readings"].queue.url
    })

    client-request-case-management = merge({
      SERVER_PORT = "8080"
      # Staff read guard: every request asks User Management for the caller's current role. Unset, it
      # defaulted to localhost and refused every signed-in request as "could not be authorized".
      USER_MANAGEMENT_URL            = "http://user-management.crm.local:8080"
      SPRING_DATASOURCE_URL          = "jdbc:postgresql://${module.aurora.endpoint}:5432/client_request_case_management?${local.jdbc_tls}"
      CRM_COGNITO_ISSUER_URI         = local.issuer
      CRM_COGNITO_JWK_SET_URI        = "${local.issuer}/.well-known/jwks.json"
      CRM_COGNITO_ALLOWED_CLIENT_IDS = module.cognito.human_client.id
      # The guard asks with Case Desk's own machine token; the staff member's token stays here.
      CRM_USER_MANAGEMENT_CLIENT_ID  = module.cognito.machine_client_ids["case-service"]
      CRM_COGNITO_TOKEN_URI          = local.token_endpoint
      CRM_CLIENT_MANAGEMENT_BASE_URL = "http://client-management.crm.local:8080"
      # Google must list {this}/api/v1/mailbox/callback as a redirect URI. The
      # CloudFront name changes when dev is recreated, so re-register it then.
      CRM_GMAIL_REDIRECT_BASE_URL = local.website_url
      CRM_GMAIL_FRONTEND_BASE_URL = local.website_url
      CRM_GMAIL_CREDENTIAL_KEY_ID = "dev-v1"
      CRM_CLASSIFICATION_PROVIDER = var.case_classification_model_id == "" ? "keywords" : "bedrock"
      CRM_CLASSIFICATION_MODEL_ID = var.case_classification_model_id
      CRM_CLASSIFICATION_REGION   = var.aws_region
      # Client memory's Speak option: Amazon Transcribe streaming in this region, opened by the browser.
      CRM_TRANSCRIPTION_PROVIDER = "transcribe"
      CRM_TRANSCRIPTION_REGION   = var.aws_region
      # Attachments are stored in the documents bucket and read by the document reader Lambda.
      CRM_DOCUMENTS_PROVIDER           = "reader"
      CRM_DOCUMENTS_REGION             = var.aws_region
      CRM_DOCUMENTS_BUCKET             = aws_s3_bucket.documents.bucket
      CRM_DOCUMENTS_READS_QUEUE_URL    = module.document_queue["document-reads"].queue.url
      CRM_DOCUMENTS_READINGS_QUEUE_URL = module.document_queue["document-readings"].queue.url
      CRM_AUDIT_PUBLISHING_ENABLED     = "true"
      CRM_AUDIT_EVENT_BUS_NAME         = aws_cloudwatch_event_bus.main.name
      CRM_AUDIT_EVENT_BUS_REGION       = var.aws_region
      CRM_AUDIT_LEGAL_ENTITY_ID        = var.legal_entity_id
      # GDPR erasure: client.erased from Client Management (client-erasure.tf).
      CRM_CLIENT_ERASURE_QUEUE_URL = module.client_erasure_queue["cases"].queue.url
      }, var.enable_case_gmail ? {
      # Gmail intake: new emails are queued here and sorted into cases by a worker (case-intake.tf).
      CRM_GMAIL_INTAKE_QUEUE_URL = module.case_intake_queue[0].queue.url
      } : {}, var.enable_notetaker ? {
      # Client memory's notetaker: Vexa inside the VPC (notetaker.tf).
      CRM_NOTETAKER_PROVIDER = "vexa"
      CRM_NOTETAKER_BASE_URL = local.vexa_url
    } : {})


  }

  database_environment = {
    engagement-outreach = {
      username = "CRM_OUTREACH_DB_USERNAME", password = "CRM_OUTREACH_DB_PASSWORD"
    }
    user-management = {
      username = "DB_USERNAME", password = "DB_PASSWORD"
    }

    client-management = {
      username = "DB_USERNAME", password = "DB_PASSWORD"
    }

    client-request-case-management = {
      username = "SPRING_DATASOURCE_USERNAME", password = "SPRING_DATASOURCE_PASSWORD"
    }

  }

  extra_secrets = {
    engagement-outreach = {
      CRM_OUTREACH_MACHINE_CLIENT_SECRET = "${aws_secretsmanager_secret.runtime["outreach-machine"].arn}:client_secret::"
      CRM_OUTREACH_AUDIT_KEY             = aws_secretsmanager_secret.runtime["outreach-audit"].arn
    }
    user-management = {
      NOTIFICATION_SENDER_ADDRESS = data.aws_secretsmanager_secret.operator["sender-address"].arn
    }

    # The bank credentials go only to the import task (transaction-import.tf).
    client-management = {
      CRM_SES_FROM_ADDRESS  = data.aws_secretsmanager_secret.operator["sender-address"].arn
      CRM_CRYPTO_SECRET_KEY = aws_secretsmanager_secret.runtime["client-crypto"].arn
      # The NRIC/FIN index (HMAC) key, apart from the encryption key so the two rotate independently.
      CRM_NRIC_INDEX_KEY                = aws_secretsmanager_secret.runtime["client-nric-index"].arn
      CRM_USER_MANAGEMENT_CLIENT_SECRET = "${aws_secretsmanager_secret.runtime["client-machine"].arn}:client_secret::"
    }

    client-request-case-management = merge({
      CRM_GMAIL_CREDENTIAL_ENCRYPTION_KEY = aws_secretsmanager_secret.runtime["case-crypto"].arn
      CRM_USER_MANAGEMENT_CLIENT_SECRET   = "${aws_secretsmanager_secret_version.machine["case-machine"].arn}:client_secret::"
      }, var.enable_case_gmail ? {
      CRM_GMAIL_GOOGLE_CLIENT_ID     = "${data.aws_secretsmanager_secret.operator["gmail"].arn}:google_client_id::"
      CRM_GMAIL_GOOGLE_CLIENT_SECRET = "${data.aws_secretsmanager_secret.operator["gmail"].arn}:google_client_secret::"
      } : {}, var.enable_notetaker ? {
      CRM_NOTETAKER_API_KEY = aws_secretsmanager_secret.runtime["notetaker-vexa-key"].arn
    } : {})


  }

}
