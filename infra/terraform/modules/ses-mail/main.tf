# Amazon SES as the platform SMTP sender for the notification module.
#
# Creates: one SES email identity (verification email is sent by AWS and
# must be confirmed by the mailbox owner before sending works), one IAM
# user restricted to ses:SendEmail/SendRawEmail, and its SES SMTP
# credentials stored in Secrets Manager. The backend receives only
# secret:// references plus ECS secret injection; no plaintext credential
# is committed. SES sandbox: sending is limited to verified identities
# until production access is granted (separate AWS request).

resource "aws_ses_email_identity" "sender" {
  email = var.sender_email
}

resource "aws_iam_user" "smtp" {
  name = "${var.name}-ses-smtp"
  tags = var.tags
}

resource "aws_iam_user_policy" "send_only" {
  name = "${var.name}-ses-send-only"
  user = aws_iam_user.smtp.name

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect   = "Allow"
      Action   = ["ses:SendEmail", "ses:SendRawEmail"]
      Resource = aws_ses_email_identity.sender.arn
    }]
  })
}

resource "aws_iam_access_key" "smtp" {
  user = aws_iam_user.smtp.name
}

resource "aws_secretsmanager_secret" "smtp" {
  name                    = "${var.name}/notification/ses-smtp"
  description             = "SES SMTP credentials for the notification module (username/password JSON)."
  recovery_window_in_days = 0
  tags                    = var.tags
}

resource "aws_secretsmanager_secret_version" "smtp" {
  secret_id = aws_secretsmanager_secret.smtp.id
  secret_string = jsonencode({
    username = aws_iam_access_key.smtp.id
    password = aws_iam_access_key.smtp.ses_smtp_password_v4
  })
}
