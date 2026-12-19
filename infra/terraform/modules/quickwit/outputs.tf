output "service_name" {
  description = "ECS service name"
  value       = aws_ecs_service.quickwit.name
}

output "bucket_name" {
  description = "S3 bucket holding index splits"
  value       = aws_s3_bucket.quickwit.bucket
}

output "url" {
  description = "Internal Quickwit REST base URL (Cloud Map private DNS)"
  value       = local.quickwit_url
}

output "bootstrap_task_definition" {
  description = "Family of the one-off metastore bootstrap task definition"
  value       = aws_ecs_task_definition.bootstrap.family
}

output "security_group_id" {
  description = "Quickwit SG id; database module adds it as an additional DB client"
  value       = aws_security_group.quickwit.id
}

output "ecr_repository_url" {
  description = "ECR mirror target for the Quickwit image (recover-dev.sh crane copy)"
  value       = aws_ecr_repository.quickwit.repository_url
}

output "metastore_secret_arn" {
  description = "Secrets Manager ARN with metastore credentials JSON; never output the value"
  value       = aws_secretsmanager_secret.metastore.arn
}

# Backend wiring. ecs_environment depends only on locals/vars so the
# backend module can consume it while this module consumes the backend SG
# without a dependency cycle.
output "ecs_environment" {
  description = "Plain env for the backend ECS task (merge into extra_environment)"
  value = {
    QUICKWIT_ENABLED                     = "true"
    QUICKWIT_BASE_URL                    = local.quickwit_url
    QUICKWIT_METASTORE_BOOTSTRAP_ENABLED = "true"
    QUICKWIT_METASTORE_DB                = local.metastore_db
    QUICKWIT_METASTORE_USER              = local.metastore_user
  }
}

output "ecs_secrets" {
  description = "ECS secrets map name -> valueFrom for backend module extra_secrets"
  value = {
    QUICKWIT_METASTORE_PASSWORD = "${aws_secretsmanager_secret.metastore.arn}:password::"
  }
}

output "ecs_secret_arns" {
  description = "Secret ARNs the backend ECS execution role must be allowed to read"
  value       = [aws_secretsmanager_secret.metastore.arn]
}
