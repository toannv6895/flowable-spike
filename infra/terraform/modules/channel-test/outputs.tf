output "sqs_queue_url" {
  description = "SQS test queue URL (use as channel destination, or use the queue name)"
  value       = var.enable_channel_test ? aws_sqs_queue.channel_test[0].url : null
}

output "sqs_queue_name" {
  value = var.enable_channel_test ? aws_sqs_queue.channel_test[0].name : null
}

output "sqs_queue_arn" {
  value = var.enable_channel_test ? aws_sqs_queue.channel_test[0].arn : null
}

output "sqs_dlq_url" {
  value = var.enable_channel_test ? aws_sqs_queue.channel_test_dlq[0].url : null
}

output "sns_topic_arn" {
  description = "SNS test topic ARN (channel destination for sns outbound)"
  value       = var.enable_channel_test ? aws_sns_topic.channel_test[0].arn : null
}

output "msk_bootstrap_brokers_sasl_scram" {
  description = "MSK SASL/SCRAM bootstrap brokers (port 9096); null when enable_msk=false"
  value       = var.enable_msk ? aws_msk_cluster.channel_test[0].bootstrap_brokers_sasl_scram : null
}

output "msk_cluster_arn" {
  value = var.enable_msk ? aws_msk_cluster.channel_test[0].arn : null
}

output "msk_scram_secret_arn" {
  description = "Secrets Manager ARN for ECS secret injection (password key); never output the value"
  value       = var.enable_msk ? aws_secretsmanager_secret.msk_scram[0].arn : null
}

output "msk_username" {
  value = var.enable_msk ? local.msk_user : null
}

# ECS wiring for the backend module. Spring Boot relaxed binding:
#   spike.eventregistry.aws.enabled   <- SPIKE_EVENTREGISTRY_AWS_ENABLED
#   spike.eventregistry.aws.region    <- SPIKE_EVENTREGISTRY_AWS_REGION
#   spike.eventregistry.kafka.enabled <- SPIKE_EVENTREGISTRY_KAFKA_ENABLED
#   spike.eventregistry.kafka.bootstrap-servers
#                                     <- SPIKE_EVENTREGISTRY_KAFKA_BOOTSTRAP_SERVERS
#   spike.eventregistry.kafka.security-protocol
#                                     <- SPIKE_EVENTREGISTRY_KAFKA_SECURITY_PROTOCOL
#   spike.eventregistry.kafka.sasl-mechanism
#                                     <- SPIKE_EVENTREGISTRY_KAFKA_SASL_MECHANISM
#   spike.eventregistry.kafka.username
#                                     <- SPIKE_EVENTREGISTRY_KAFKA_USERNAME
#   spike.eventregistry.kafka.password-secret = secret://msk-password
#     resolved by EventSecretResolver from env EVENT_SECRET_MSK_PASSWORD,
#     injected via ECS secrets (valueFrom ...:password::), never plain env.
output "ecs_environment" {
  description = "Extra env for backend ECS task (merge into extra_environment); empty unless a toggle is on"
  value = merge(
    var.enable_channel_test ? {
      SPIKE_EVENTREGISTRY_AWS_ENABLED = "true"
      SPIKE_EVENTREGISTRY_AWS_REGION  = var.region
    } : {},
    var.enable_msk ? {
      SPIKE_EVENTREGISTRY_KAFKA_ENABLED           = "true"
      SPIKE_EVENTREGISTRY_KAFKA_BOOTSTRAP_SERVERS = aws_msk_cluster.channel_test[0].bootstrap_brokers_sasl_scram
      SPIKE_EVENTREGISTRY_KAFKA_SECURITY_PROTOCOL = "SASL_SSL"
      SPIKE_EVENTREGISTRY_KAFKA_SASL_MECHANISM    = "SCRAM-SHA-512"
      SPIKE_EVENTREGISTRY_KAFKA_USERNAME          = local.msk_user
      SPIKE_EVENTREGISTRY_KAFKA_PASSWORD_SECRET   = "secret://msk-password"
    } : {},
  )
}

output "ecs_secrets" {
  description = "ECS secrets map name -> valueFrom for backend module extra_secrets"
  value = var.enable_msk ? {
    EVENT_SECRET_MSK_PASSWORD = "${aws_secretsmanager_secret.msk_scram[0].arn}:password::"
  } : {}
}

output "ecs_secret_arns" {
  description = "Secret ARNs the ECS execution role must be allowed to read"
  value       = var.enable_msk ? [aws_secretsmanager_secret.msk_scram[0].arn] : []
}

output "ecs_kms_key_arns" {
  description = "KMS key ARNs the ECS execution role must be allowed to Decrypt (SCRAM secret uses a customer-managed key)"
  value       = var.enable_msk ? [aws_kms_key.msk_scram[0].arn] : []
}
