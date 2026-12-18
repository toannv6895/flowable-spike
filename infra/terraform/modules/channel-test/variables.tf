# Channel/Event real-AWS test resources (SQS/SNS/MSK).
# PREP COPY: based on flowable-spike-infra-sync (infra 4920543-era tree).
# Before any real apply, rebase/reconcile onto the latest infra head.
# Both toggles default to false: no cost until explicitly enabled.

variable "name" {
  description = "Name prefix, e.g. orchestrate-dev"
  type        = string
}

variable "enable_channel_test" {
  description = "Create SQS queue+DLQ, SNS topic+subscription and task-role IAM for channel tests"
  type        = bool
  default     = false
}

variable "enable_msk" {
  description = "Create MSK provisioned cluster (2x kafka.t3.small). Costs ~USD 84/month + storage in ap-southeast-1 if left running; set false and apply to destroy after the test"
  type        = bool
  default     = false
}

variable "region" {
  description = "AWS region (must match the app region property)"
  type        = string
  default     = "ap-southeast-1"
}

variable "vpc_id" {
  type = string
}

variable "private_subnet_ids" {
  description = "Private app subnets, one per AZ (MSK needs 2)"
  type        = list(string)
}

variable "ecs_security_group_id" {
  description = "Backend ECS task security group; only this SG may reach MSK SASL/SCRAM 9096"
  type        = string
}

variable "task_role_name" {
  description = "ECS task role name; SQS/SNS least-privilege policy attaches here (default AWS credential chain in the app)"
  type        = string
}

variable "msk_kafka_version" {
  description = "MSK Kafka version; verify the newest supported 3.x in ap-southeast-1 before apply"
  type        = string
  default     = "3.8.x"
}

variable "msk_broker_storage_gb" {
  description = "EBS storage per MSK broker (GB); minimum sensible for a short test"
  type        = number
  default     = 10
}

variable "tags" {
  type    = map(string)
  default = {}
}
