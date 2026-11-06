resource "aws_cognito_user_pool" "main" {
  name = var.name
  # Plus: access token customization (scopesToAdd) needs Essentials or above, and the user-activity
  # log below needs Plus with threat protection on. Plus has no free tier (about USD 0.020 per MAU).
  user_pool_tier = "PLUS"
  # Threat protection in audit-only mode: Cognito scores and logs each sign-in but never blocks one.
  user_pool_add_ons {
    advanced_security_mode = "AUDIT"
  }
  # User Management creates each provider user with the CRM user UUID as the
  # username and the email as an alias, so staff still sign in with their email.
  # Email-only usernames reject that create. Changing this replaces the pool.
  alias_attributes         = ["email"]
  auto_verified_attributes = ["email"]
  username_configuration {
    case_sensitive = false
  }
  # OPTIONAL: Cognito asks for a code only from users who have registered an authenticator app.
  # "ON" would force every user, including the configured evaluation accounts, through setup. The
  # sign-in page registers an authenticator for each new user, and User Management refuses to
  # activate anyone without one, except the accounts on its TOTP_EXEMPT_EMAILS list.
  mfa_configuration = "OPTIONAL"
  software_token_mfa_configuration {
    enabled = true
  }

  admin_create_user_config {
    allow_admin_create_user_only = true
    # Each new pool has a new website address, so the invitation says where to sign in.
    # Cognito requires {username} and {####} (the temporary password) in both messages.
    invite_message_template {
      email_subject = "Your Scrooge CRM sign-in"
      email_message = <<-EOT
        <p>You have been invited to Scrooge CRM.</p>
        <p>Sign in at <a href="${var.website_url}">${var.website_url}</a> with your email address and this temporary password: <b>{####}</b></p>
        <p>You will then choose your own password. The temporary password expires in 7 days.</p>
        <p style="color:#666">Account ID (you can sign in with your email instead): {username}</p>
      EOT
      sms_message   = "Scrooge CRM: sign in at ${var.website_url} as {username} with temporary password {####}"
    }
  }

  lambda_config {
    pre_token_generation_config {
      lambda_arn     = aws_lambda_function.pre_token.arn
      lambda_version = "V2_0"
    }
  }

  password_policy {
    minimum_length    = 12
    require_lowercase = true
    require_uppercase = true
    require_numbers   = true
    require_symbols   = true
  }

}

resource "aws_cognito_user_pool_domain" "main" {
  domain       = "${var.name}-${var.account_id}"
  user_pool_id = aws_cognito_user_pool.main.id
}

resource "aws_cognito_resource_server" "user" {
  identifier   = "user-management"
  name         = "User Management"
  user_pool_id = aws_cognito_user_pool.main.id
  dynamic "scope" {
    for_each = toset(["authorization.check", "audit-events.write", "audit-events.read"])
    content {
      scope_name        = scope.value
      scope_description = scope.value
    }

  }

}

resource "aws_cognito_resource_server" "client" {
  identifier   = "client-management"
  name         = "Client Management"
  user_pool_id = aws_cognito_user_pool.main.id
  dynamic "scope" {
    # accounts.* guard Client Management's account and transaction routes (consolidated from the
    # former Account service).
    for_each = toset(["clients.read", "clients.write", "internal.access", "accounts.read", "accounts.write"])
    content {
      scope_name        = scope.value
      scope_description = scope.value
    }

  }

}

resource "aws_cognito_resource_server" "outreach" {
  identifier   = "engagement-outreach"
  name         = "Engagement Outreach"
  user_pool_id = aws_cognito_user_pool.main.id
  dynamic "scope" {
    for_each = toset(["outreach.read", "outreach.write"])
    content {
      scope_name        = scope.value
      scope_description = scope.value
    }
  }
}

resource "aws_cognito_user_pool_client" "human" {
  name                          = "${var.name}-human"
  user_pool_id                  = aws_cognito_user_pool.main.id
  generate_secret               = false
  explicit_auth_flows           = ["ALLOW_USER_PASSWORD_AUTH", "ALLOW_USER_SRP_AUTH", "ALLOW_REFRESH_TOKEN_AUTH"]
  prevent_user_existence_errors = "ENABLED"
}

resource "aws_cognito_user_pool_client" "machine" {
  for_each                             = var.machine_scopes
  name                                 = "${var.name}-${each.key}"
  user_pool_id                         = aws_cognito_user_pool.main.id
  generate_secret                      = true
  allowed_oauth_flows_user_pool_client = true
  allowed_oauth_flows                  = ["client_credentials"]
  allowed_oauth_scopes                 = each.value
  supported_identity_providers         = ["COGNITO"]
  prevent_user_existence_errors        = "ENABLED"
  depends_on                           = [aws_cognito_resource_server.user, aws_cognito_resource_server.client]
}

# Adds var.human_scopes to staff access tokens; see pre_token/index.py.
data "archive_file" "pre_token" {
  type        = "zip"
  source_file = "${path.module}/pre_token/index.py"
  output_path = "${path.module}/.build/pre_token.zip"
}

data "aws_iam_policy_document" "pre_token_trust" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["lambda.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "pre_token" {
  name               = "${var.name}-cognito-pre-token"
  assume_role_policy = data.aws_iam_policy_document.pre_token_trust.json
}

resource "aws_iam_role_policy_attachment" "pre_token_logs" {
  role       = aws_iam_role.pre_token.name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AWSLambdaBasicExecutionRole"
}

resource "aws_cloudwatch_log_group" "pre_token" {
  name              = "/aws/lambda/${var.name}-cognito-pre-token"
  retention_in_days = 14
}

resource "aws_lambda_function" "pre_token" {
  function_name    = "${var.name}-cognito-pre-token"
  role             = aws_iam_role.pre_token.arn
  runtime          = "python3.13"
  handler          = "index.handler"
  filename         = data.archive_file.pre_token.output_path
  source_code_hash = data.archive_file.pre_token.output_base64sha256
  timeout          = 5
  environment {
    variables = { SCOPES = join(" ", var.human_scopes) }
  }
  depends_on = [aws_iam_role_policy_attachment.pre_token_logs, aws_cloudwatch_log_group.pre_token]
}

resource "aws_lambda_permission" "pre_token" {
  statement_id  = "AllowCognitoInvoke"
  action        = "lambda:InvokeFunction"
  function_name = aws_lambda_function.pre_token.function_name
  principal     = "cognito-idp.amazonaws.com"
  source_arn    = aws_cognito_user_pool.main.arn
}

# Cognito's own record of each sign-in, pass or fail, exported to CloudWatch Logs. It exists only on
# the Plus tier with threat protection on (above). Delivery is best effort. The log group is under
# /aws/vendedlogs/, as AWS advises, so the resource policy Cognito's delivery adds stays small.
resource "aws_cloudwatch_log_group" "user_activity" {
  name              = "/aws/vendedlogs/cognito/${var.name}/user-activity"
  retention_in_days = 30
  kms_key_id        = var.kms_key_arn
}

resource "aws_cognito_log_delivery_configuration" "user_activity" {
  user_pool_id = aws_cognito_user_pool.main.id
  log_configurations {
    event_source = "userAuthEvents"
    log_level    = "INFO"
    cloud_watch_logs_configuration {
      log_group_arn = aws_cloudwatch_log_group.user_activity.arn
    }
  }
}
