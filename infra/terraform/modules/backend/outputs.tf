output "alb_dns_name" {
  value = aws_lb.this.dns_name
}

output "ecr_repository_url" {
  value = aws_ecr_repository.backend.repository_url
}

output "ecs_cluster_name" {
  value = aws_ecs_cluster.this.name
}

output "ecs_service_name" {
  value = aws_ecs_service.backend.name
}

output "ecs_security_group_id" {
  value = aws_security_group.ecs.id
}

output "form_files_bucket" {
  value = aws_s3_bucket.form_files.bucket
}

output "app_secret_arn" {
  value = aws_secretsmanager_secret.app.arn
}

output "task_role_arn" {
  value = aws_iam_role.task.arn
}

output "task_role_name" {
  value = aws_iam_role.task.name
}
