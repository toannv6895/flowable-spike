variable "name" {
  type = string
}

variable "vpc_id" {
  type = string
}

variable "subnet_ids" {
  description = "Private DB subnet ids (2 AZ)"
  type        = list(string)
}

variable "backend_security_group_id" {
  description = "Security group của ECS backend, nguồn chính được vào DB"
  type        = string
}

variable "additional_client_security_group_ids" {
  description = "SG client bổ sung được vào PostgreSQL 5432 (vd Quickwit metastore); rỗng = chỉ backend"
  type        = list(string)
  default     = []
}

variable "engine_version" {
  description = "Chi khai major version; RDS tu chon minor moi nhat va tu nang minor"
  type        = string
  default     = "17"
}

variable "instance_class" {
  type    = string
  default = "db.t4g.medium"
}

variable "allocated_storage" {
  type    = number
  default = 20
}

variable "max_allocated_storage" {
  type    = number
  default = 100
}

variable "db_name" {
  type    = string
  default = "orchestrate"
}

variable "master_username" {
  type    = string
  default = "orchestrate_admin"
}

variable "multi_az" {
  type    = bool
  default = false
}

variable "backup_retention_period" {
  type    = number
  default = 7
}

variable "deletion_protection" {
  type    = bool
  default = false
}

variable "skip_final_snapshot" {
  type    = bool
  default = true
}

variable "performance_insights_enabled" {
  type    = bool
  default = false
}

variable "tags" {
  type    = map(string)
  default = {}
}
