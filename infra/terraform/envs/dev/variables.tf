variable "project" {
  type    = string
  default = "orchestrate"
}

variable "environment" {
  type    = string
  default = "dev"
}

variable "region" {
  type    = string
  default = "ap-southeast-1"
}

variable "vpc_cidr" {
  type    = string
  default = "10.0.0.0/16"
}

variable "nat_gateway_count" {
  type    = number
  default = 1
}

variable "db_instance_class" {
  type    = string
  default = "db.t4g.medium"
}

variable "db_allocated_storage" {
  type    = number
  default = 20
}

variable "db_multi_az" {
  type    = bool
  default = false
}

variable "db_backup_retention_period" {
  type    = number
  default = 7
}

variable "db_deletion_protection" {
  type    = bool
  default = false
}

variable "db_skip_final_snapshot" {
  type    = bool
  default = true
}

variable "db_performance_insights" {
  type    = bool
  default = false
}

variable "image_tag" {
  description = "Tag image backend trong ECR, nen dung git SHA"
  type        = string
  default     = "latest"
}

variable "task_cpu" {
  type    = number
  default = 1024
}

variable "task_memory" {
  type    = number
  default = 2048
}

variable "desired_count" {
  type    = number
  default = 1
}

variable "autoscaling_enabled" {
  type    = bool
  default = false
}

variable "autoscaling_max" {
  type    = number
  default = 4
}

variable "extra_environment" {
  description = "Bien moi truong them cho backend (OIDC issuer/client id...), khong chua secret"
  type        = map(string)
  default     = {}
}

variable "alarm_email" {
  type    = string
  default = ""
}

variable "ses_sender_email" {
  description = "SES sender identity for notification mail; empty disables SES mail"
  type        = string
  default     = "tona6895@gmail.com"
}

variable "enable_channel_test" {
  description = "Bat SQS/SNS test resources + IAM + app aws.enabled (mac dinh false)"
  type        = bool
  default     = false
}

variable "enable_msk" {
  description = "Bat MSK 2x kafka.t3.small de test Kafka (~84 USD/thang neu de chay; test xong tat roi apply de destroy)"
  type        = bool
  default     = false
}

variable "enable_quickwit" {
  description = "Bat Quickwit audit index (ECS 512/2048 + S3 + metastore tren RDS hien co, ~27 USD/thang). Tat = khong tao resource va khong merge env vao backend"
  type        = bool
  default     = true
}

variable "quickwit_image" {
  description = "Image Quickwit override; rong = ECR mirror :0.9.3 (recover tu mirror tu Docker Hub), dat quickwit/quickwit:0.9.3 de pull Docker Hub qua NAT"
  type        = string
  default     = ""
}

variable "quickwit_task_cpu" {
  type    = number
  default = 512
}

variable "quickwit_task_memory" {
  type    = number
  default = 2048
}

variable "quickwit_desired_count" {
  description = "Giu 1: single node giu metastore/indexer"
  type        = number
  default     = 1
}
