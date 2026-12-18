# Channel/Event real-AWS test: SQS + SNS (+ optional MSK).
#
# Design notes (verified against app code in flowable-spike-infra-sync):
# - App uses the AWS SDK default credential chain when a channel has no
#   credentialsSecretRef, i.e. the ECS task role. No access keys anywhere.
# - AwsSdkChannelClient calls: SQS SendMessage/ReceiveMessage/DeleteMessage/
#   GetQueueAttributes (test-connection)/GetQueueUrl (when destination is a
#   queue name, not a URL); SNS Publish/GetTopicAttributes (test-connection).
# - MSK auth: SASL/SCRAM only. The app has no MSK IAM auth library, and its
#   JAAS builder currently hardcodes PlainLoginModule (see test plan:
#   ScramLoginModule code fix is REQUIRED before the MSK test can pass).
# - Destroy MSK after the test = enable_msk=false + apply. SQS/SNS test
#   resources are ~free; enable_channel_test=false removes them too.

terraform {
  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 5.70"
    }
    random = {
      source  = "hashicorp/random"
      version = "~> 3.6"
    }
  }
}

locals {
  queue_name = "${var.name}-channel-test"
  topic_name = "${var.name}-channel-test"
  msk_user   = "orchestrate-channel-test"
}

# ---------------------------------------------------------------- SQS / SNS

resource "aws_sqs_queue" "channel_test_dlq" {
  count = var.enable_channel_test ? 1 : 0

  name                      = "${local.queue_name}-dlq"
  message_retention_seconds = 1209600 # 14 days, so failures stay inspectable
  tags                      = var.tags
}

resource "aws_sqs_queue" "channel_test" {
  count = var.enable_channel_test ? 1 : 0

  name                       = local.queue_name
  visibility_timeout_seconds = 60
  message_retention_seconds  = 345600 # 4 days
  receive_wait_time_seconds  = 5      # matches app long-poll default

  redrive_policy = jsonencode({
    deadLetterTargetArn = aws_sqs_queue.channel_test_dlq[0].arn
    maxReceiveCount     = 3
  })

  tags = var.tags
}

resource "aws_sns_topic" "channel_test" {
  count = var.enable_channel_test ? 1 : 0

  name = local.topic_name
  tags = var.tags
}

# SNS -> SQS subscription lets the test verify SNS outbound delivery by
# reading the same queue the SQS inbound channel polls. raw_message_delivery
# keeps the body identical to the published event JSON (no SNS envelope),
# so the inbound pipeline sees the same payload as a direct SQS send.
resource "aws_sns_topic_subscription" "channel_test_sqs" {
  count = var.enable_channel_test ? 1 : 0

  topic_arn            = aws_sns_topic.channel_test[0].arn
  protocol             = "sqs"
  endpoint             = aws_sqs_queue.channel_test[0].arn
  raw_message_delivery = true
}

resource "aws_sqs_queue_policy" "channel_test_sns" {
  count = var.enable_channel_test ? 1 : 0

  queue_url = aws_sqs_queue.channel_test[0].id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Sid       = "AllowSnsTopicSend"
      Effect    = "Allow"
      Principal = { Service = "sns.amazonaws.com" }
      Action    = "sqs:SendMessage"
      Resource  = aws_sqs_queue.channel_test[0].arn
      Condition = {
        ArnEquals = { "aws:SourceArn" = aws_sns_topic.channel_test[0].arn }
      }
    }]
  })
}

# Least-privilege task-role policy: exactly the calls AwsSdkChannelClient
# makes, on exactly the test queue/topic. GetQueueUrl has no resource-level
# permission in IAM, so it is scoped by condition-free "*" (read-only lookup
# by name); drop it if channels use the queue URL as destination.
resource "aws_iam_role_policy" "task_channel_test" {
  count = var.enable_channel_test ? 1 : 0

  name = "${var.name}-task-channel-test"
  role = var.task_role_name
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid    = "SqsChannelTestQueue"
        Effect = "Allow"
        Action = [
          "sqs:SendMessage",
          "sqs:ReceiveMessage",
          "sqs:DeleteMessage",
          "sqs:GetQueueAttributes",
        ]
        Resource = [aws_sqs_queue.channel_test[0].arn]
      },
      {
        Sid      = "SqsGetQueueUrlByName"
        Effect   = "Allow"
        Action   = ["sqs:GetQueueUrl"]
        Resource = ["*"]
      },
      {
        Sid    = "SnsChannelTestTopic"
        Effect = "Allow"
        Action = [
          "sns:Publish",
          "sns:GetTopicAttributes",
        ]
        Resource = [aws_sns_topic.channel_test[0].arn]
      },
    ]
  })
}

# ---------------------------------------------------------------------- MSK
# Provisioned, smallest shape: 2 brokers kafka.t3.small across 2 AZs.
# ~USD 0.0578/broker-hour in ap-southeast-1 => ~USD 84/month + storage if
# left running, ~USD 2.8/day. Destroy right after the test.

resource "aws_security_group" "msk" {
  count = var.enable_msk ? 1 : 0

  name        = "${var.name}-msk"
  description = "MSK channel test: SASL/SCRAM 9096 from backend ECS tasks only"
  vpc_id      = var.vpc_id

  ingress {
    description     = "SASL/SCRAM from backend ECS tasks"
    from_port       = 9096
    to_port         = 9096
    protocol        = "tcp"
    security_groups = [var.ecs_security_group_id]
  }

  egress {
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"]
  }

  tags = var.tags
}

# MSK SCRAM secrets must be encrypted with a customer-managed KMS key
# (AWS-managed aws/secretsmanager key is not accepted for SCRAM association).
resource "aws_kms_key" "msk_scram" {
  count = var.enable_msk ? 1 : 0

  description             = "MSK SASL/SCRAM secret encryption (channel test)"
  deletion_window_in_days = 7
  enable_key_rotation     = true
  tags                    = var.tags
}

resource "random_password" "msk_scram" {
  count = var.enable_msk ? 1 : 0

  length  = 32
  special = false # keep JAAS string escaping trivial in the app
}

# Name must start with AmazonMSK_ for SCRAM secret association.
# Value is generated, never written to any file or output. It also lives in
# Terraform state (S3 backend) - same trust level as the RDS master secret.
resource "aws_secretsmanager_secret" "msk_scram" {
  count = var.enable_msk ? 1 : 0

  name                    = "AmazonMSK_${var.name}-channel-test"
  description             = "MSK SASL/SCRAM user for channel test; injected into ECS as EVENT_SECRET_MSK_PASSWORD"
  kms_key_id              = aws_kms_key.msk_scram[0].arn
  recovery_window_in_days = 0 # recreate same name immediately after destroy
  tags                    = var.tags
}

resource "aws_secretsmanager_secret_version" "msk_scram" {
  count = var.enable_msk ? 1 : 0

  secret_id = aws_secretsmanager_secret.msk_scram[0].id
  secret_string = jsonencode({
    username = local.msk_user
    password = random_password.msk_scram[0].result
  })
}

# auto.create.topics.enable: the app KafkaAdmin has autoCreate=false, so the
# test topic must either be pre-created or broker auto-create must be on.
# For a throwaway test cluster, auto-create + replication factor 2 (2 brokers)
# is the pragmatic choice; note it in the plan as test-only.
resource "aws_msk_configuration" "channel_test" {
  count = var.enable_msk ? 1 : 0

  name           = "${var.name}-channel-test"
  kafka_versions = [var.msk_kafka_version]

  server_properties = <<-PROPERTIES
    auto.create.topics.enable=true
    default.replication.factor=2
    min.insync.replicas=1
    num.partitions=1
    log.retention.hours=24
  PROPERTIES
}

resource "aws_msk_cluster" "channel_test" {
  count = var.enable_msk ? 1 : 0

  cluster_name           = "${var.name}-channel-test"
  kafka_version          = var.msk_kafka_version
  number_of_broker_nodes = 2

  broker_node_group_info {
    instance_type   = "kafka.t3.small"
    client_subnets  = slice(var.private_subnet_ids, 0, 2)
    security_groups = [aws_security_group.msk[0].id]

    storage_info {
      ebs_storage_info {
        volume_size = var.msk_broker_storage_gb
      }
    }
  }

  client_authentication {
    sasl {
      scram = true
    }
  }

  encryption_info {
    encryption_in_transit {
      client_broker = "TLS"
      in_cluster    = true
    }
  }

  configuration_info {
    arn      = aws_msk_configuration.channel_test[0].arn
    revision = aws_msk_configuration.channel_test[0].latest_revision
  }

  tags = var.tags
}

resource "aws_msk_scram_secret_association" "channel_test" {
  count = var.enable_msk ? 1 : 0

  cluster_arn     = aws_msk_cluster.channel_test[0].arn
  secret_arn_list = [aws_secretsmanager_secret.msk_scram[0].arn]

  depends_on = [aws_secretsmanager_secret_version.msk_scram]
}
