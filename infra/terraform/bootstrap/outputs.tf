output "tfstate_bucket" {
  value = aws_s3_bucket.tfstate.bucket
}

output "tfstate_lock_table" {
  value = aws_dynamodb_table.tfstate_lock.name
}

output "github_actions_role_arn" {
  description = "Dien vao GitHub Actions (aws-actions/configure-aws-credentials role-to-assume)"
  value       = aws_iam_role.github_actions.arn
}
