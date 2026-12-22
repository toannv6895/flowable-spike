# Cognito user pool for Orchestrate BFF OIDC (Olivia directed
# 2026-12-22). Username sign-in (admin account), admin-create only,
# optional TOTP MFA, custom:tenant_id write-locked at the client.
# The live pool created 2026-12-22 via CLI is imported into this
# module state before the next apply; do not apply from a stale tree.
variable "domain_prefix" { type = string }
variable "callback_urls" { type = list(string) }
variable "logout_urls" { type = list(string) }
variable "groups" {
  type = list(string)
  default = ["admin", "access-forms", "access-slas", "access-design",
    "access-modeling", "access-modeling-write", "access-events",
    "access-channels", "access-identity-admin", "access-hub",
    "access-work", "access-inspect", "approvers", "managers", "users"]
}

resource "aws_cognito_user_pool" "this" {
  name                = "orchestrate-dev-auth"
  user_pool_tier      = "ESSENTIALS"
  deletion_protection = "INACTIVE" # raise to ACTIVE outside test windows
  mfa_configuration   = "OPTIONAL"
  software_token_mfa_configuration { enabled = true }
  admin_create_user_config { allow_admin_create_user_only = true }
  password_policy {
    minimum_length                   = 10
    require_uppercase                = true
    require_lowercase                = true
    require_numbers                  = true
    require_symbols                  = true
    temporary_password_validity_days = 3
  }
  schema {
    name                = "tenant_id"
    attribute_data_type = "String"
    mutable             = true
  }
  tags = { project = "test-army", wave = "auth", auto-delete = "true" }
}

resource "aws_cognito_user_pool_domain" "this" {
  domain                = var.domain_prefix
  user_pool_id          = aws_cognito_user_pool.this.id
  managed_login_version = 2
}

resource "aws_cognito_user_group" "this" {
  for_each     = toset(var.groups)
  name         = each.value
  user_pool_id = aws_cognito_user_pool.this.id
}

resource "aws_cognito_user_pool_client" "bff" {
  name                                 = "orchestrate-bff"
  user_pool_id                         = aws_cognito_user_pool.this.id
  generate_secret                      = true
  explicit_auth_flows                  = ["ALLOW_USER_PASSWORD_AUTH", "ALLOW_REFRESH_TOKEN_AUTH"]
  supported_identity_providers         = ["COGNITO"]
  callback_urls                        = var.callback_urls
  logout_urls                          = var.logout_urls
  allowed_oauth_flows                  = ["code"]
  allowed_oauth_scopes                 = ["openid", "profile", "email"]
  allowed_oauth_flows_user_pool_client = true
  prevent_user_existence_errors        = "ENABLED"
  enable_token_revocation              = true
  access_token_validity                = 60
  id_token_validity                    = 60
  refresh_token_validity               = 30
  token_validity_units {
    access_token  = "minutes"
    id_token      = "minutes"
    refresh_token = "days"
  }
  read_attributes  = ["email", "custom:tenant_id"]
  write_attributes = ["email"] # tenant_id write-locked
}

# Managed login v2 refuses to render ("Login pages unavailable")
# for a client with no branding style; the console auto-assigns a
# default style but CLI/Terraform do not. Default Cognito values
# are the minimal safe style; customise later in branding editor.
resource "aws_cognito_managed_login_branding" "bff" {
  user_pool_id                = aws_cognito_user_pool.this.id
  client_id                   = aws_cognito_user_pool_client.bff.id
  use_cognito_provided_values = true
}

output "pool_id" { value = aws_cognito_user_pool.this.id }
output "client_id" { value = aws_cognito_user_pool_client.bff.id }
output "issuer_uri" {
  value = "https://cognito-idp.ap-southeast-1.amazonaws.com/${aws_cognito_user_pool.this.id}"
}
output "domain" { value = aws_cognito_user_pool_domain.this.domain }
