# Quickwit audit/event index: single-node ECS Fargate service.
# Splits on S3, metastore in a dedicated database on the existing RDS.

variable "name" {
  description = "Name prefix (project-environment), e.g. orchestrate-dev"
  type        = string
}

variable "region" {
  description = "AWS region (S3 storage region + awslogs)"
  type        = string
}

variable "account_id" {
  description = "AWS account id, used to make the S3 bucket name globally unique"
  type        = string
}

variable "vpc_id" {
  type = string
}

variable "vpc_cidr" {
  description = "VPC CIDR; DNS egress (VPC resolver) is scoped to it"
  type        = string
}

variable "private_subnet_ids" {
  description = "Private app subnets for the ECS service and bootstrap task"
  type        = list(string)
}

variable "cluster_name" {
  description = "Existing ECS cluster name as a plain string (avoids a module cycle with backend)"
  type        = string
}

variable "backend_security_group_id" {
  description = "Backend ECS task SG; the only source allowed on Quickwit REST 7280, also used by the bootstrap task"
  type        = string
}

variable "database_security_group_id" {
  description = "RDS security group; Quickwit egress 5432 targets it"
  type        = string
}

variable "db_address" {
  description = "RDS instance address hosting the quickwit_metastore database"
  type        = string
}

variable "db_port" {
  type    = number
  default = 5432
}

variable "db_master_secret_arn" {
  description = "RDS-managed master secret (username/password JSON); only the bootstrap task reads it, via the execution role"
  type        = string
}

variable "image" {
  description = "Quickwit image override. Empty = mirrored ECR repo :0.9.3 (recover-dev.sh mirrors from Docker Hub after a nuke; set quickwit/quickwit:0.9.3 to pull Docker Hub through NAT instead)"
  type        = string
  default     = ""
}

variable "bootstrap_image" {
  description = "One-off psql image for metastore DB/user bootstrap (Docker Hub through NAT)"
  type        = string
  default     = "postgres:17-alpine"
}

variable "task_cpu" {
  type    = number
  default = 512
}

variable "task_memory" {
  type    = number
  default = 2048
}

variable "desired_count" {
  description = "Keep 1: single node owns the metastore/indexer; do not scale out without a cluster redesign"
  type        = number
  default     = 1
}

variable "log_retention_days" {
  type    = number
  default = 14
}

variable "tags" {
  type    = map(string)
  default = {}
}
