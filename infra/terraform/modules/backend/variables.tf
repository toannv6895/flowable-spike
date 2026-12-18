variable "name" {
  type = string
}

variable "region" {
  type = string
}

variable "account_id" {
  description = "AWS account id, dung de dat ten bucket duy nhat toan cau"
  type        = string
}

variable "vpc_id" {
  type = string
}

variable "public_subnet_ids" {
  type = list(string)
}

variable "private_subnet_ids" {
  type = list(string)
}

variable "db_address" {
  type = string
}

variable "db_port" {
  type    = number
  default = 5432
}

variable "db_name" {
  type = string
}

variable "db_master_secret_arn" {
  description = "Secret RDS master (username/password) de inject vao task"
  type        = string
}

variable "image_tag" {
  description = "Tag image backend trong ECR (immutable, nen dung git SHA)"
  type        = string
  default     = "latest"
}

variable "container_port" {
  type    = number
  default = 8080
}

variable "health_check_path" {
  description = "Can spring-boot-starter-actuator o app (xem infra/README muc 6)"
  type        = string
  default     = "/actuator/health"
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
  description = "So task; giu 1 den khi kiem chung poller an toan nhieu instance"
  type        = number
  default     = 1
}

variable "autoscaling_enabled" {
  type    = bool
  default = false
}

variable "autoscaling_max" {
  type    = number
  default = 4
}

variable "jpa_ddl_auto" {
  description = "Flyway quan bang app, Hibernate chi validate"
  type        = string
  default     = "validate"
}

variable "extra_environment" {
  description = "Bien moi truong them cho backend (OIDC, SMTP...), khong chua secret"
  type        = map(string)
  default     = {}
}

variable "log_retention_days" {
  type    = number
  default = 30
}

variable "container_insights" {
  type    = bool
  default = true
}

variable "alarm_email" {
  type    = string
  default = ""
}

variable "alb_deletion_protection" {
  type    = bool
  default = false
}

variable "force_delete_ecr" {
  type    = bool
  default = false
}

variable "force_destroy_buckets" {
  type    = bool
  default = false
}

variable "tags" {
  type    = map(string)
  default = {}
}

variable "extra_secrets" {
  description = "ECS secrets them: ten env -> valueFrom (Secrets Manager ARN[:json-key::]), vd EVENT_SECRET_MSK_PASSWORD"
  type        = map(string)
  default     = {}
}

variable "extra_secret_arns" {
  description = "ARN secret execution role duoc doc them (di kem extra_secrets)"
  type        = list(string)
  default     = []
}

variable "extra_kms_key_arns" {
  description = "ARN KMS key execution role duoc Decrypt (secret ma hoa bang customer-managed key, vd MSK SCRAM)"
  type        = list(string)
  default     = []
}
