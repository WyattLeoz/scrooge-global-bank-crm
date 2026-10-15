resource "aws_cognito_user_pool" "main" {
  name                     = var.name
  username_attributes      = ["email"]
  auto_verified_attributes = ["email"]
  mfa_configuration        = "OPTIONAL"
  software_token_mfa_configuration {
    enabled = true
  }

  admin_create_user_config {
    allow_admin_create_user_only = true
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
    for_each = toset(["clients.read", "clients.write", "internal.access"])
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

