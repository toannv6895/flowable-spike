output "identity_arn" {
  description = "SES email identity ARN."
  value       = aws_ses_email_identity.sender.arn
}

output "smtp_secret_arn" {
  description = "Secrets Manager ARN holding the SES SMTP username/password JSON."
  value       = aws_secretsmanager_secret.smtp.arn
}

output "ecs_environment" {
  description = "Plain notification mail environment for the backend ECS task."
  value = {
    NOTIFICATION_MAIL_ENABLED         = "true"
    NOTIFICATION_MAIL_HOST            = "email-smtp.${var.region}.amazonaws.com"
    NOTIFICATION_MAIL_PORT            = "587"
    NOTIFICATION_MAIL_FROM            = var.sender_email
    NOTIFICATION_MAIL_STARTTLS        = "true"
    NOTIFICATION_MAIL_SSL             = "false"
    NOTIFICATION_MAIL_USERNAME_SECRET = "secret://smtp-username"
    NOTIFICATION_MAIL_PASSWORD_SECRET = "secret://smtp-password"
  }
}

output "ecs_secrets" {
  description = "ECS secret injections resolving the secret:// references above."
  value = {
    NOTIFICATION_SECRET_SMTP_USERNAME = "${aws_secretsmanager_secret.smtp.arn}:username::"
    NOTIFICATION_SECRET_SMTP_PASSWORD = "${aws_secretsmanager_secret.smtp.arn}:password::"
  }
}

output "ecs_secret_arns" {
  description = "Secret ARNs the ECS execution role must be allowed to read."
  value       = [aws_secretsmanager_secret.smtp.arn]
}
