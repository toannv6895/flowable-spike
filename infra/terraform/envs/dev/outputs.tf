output "app_url" {
  description = "URL vao app (CloudFront, ca frontend lan /api)"
  value       = "https://${module.frontend.cloudfront_domain_name}"
}

output "cloudfront_distribution_id" {
  value = module.frontend.cloudfront_distribution_id
}

output "frontend_bucket" {
  value = module.frontend.frontend_bucket
}

output "ecr_repository_url" {
  value = module.backend.ecr_repository_url
}

output "ecs_cluster_name" {
  value = module.backend.ecs_cluster_name
}

output "ecs_service_name" {
  value = module.backend.ecs_service_name
}

output "form_files_bucket" {
  value = module.backend.form_files_bucket
}

output "app_secret_arn" {
  description = "Secret app can dien gia tri ngoai Terraform"
  value       = module.backend.app_secret_arn
}

output "db_endpoint" {
  value = module.database.endpoint
}

output "channel_test_sqs_queue_url" {
  value = module.channel_test.sqs_queue_url
}

output "channel_test_sqs_dlq_url" {
  value = module.channel_test.sqs_dlq_url
}

output "channel_test_sns_topic_arn" {
  value = module.channel_test.sns_topic_arn
}

output "channel_test_msk_bootstrap_sasl_scram" {
  value = module.channel_test.msk_bootstrap_brokers_sasl_scram
}
