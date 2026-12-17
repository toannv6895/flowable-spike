variable "name" {
  description = "Tiền tố đặt tên tài nguyên, vd orchestrate-dev"
  type        = string
}

variable "region" {
  description = "AWS region"
  type        = string
}

variable "vpc_cidr" {
  description = "CIDR của VPC"
  type        = string
  default     = "10.0.0.0/16"
}

variable "nat_gateway_count" {
  description = "Số NAT gateway: 1 cho dev, 2 cho prod (1 mỗi AZ)"
  type        = number
  default     = 1

  validation {
    condition     = contains([1, 2], var.nat_gateway_count)
    error_message = "nat_gateway_count chỉ nhận 1 hoặc 2."
  }
}

variable "tags" {
  description = "Tags chung"
  type        = map(string)
  default     = {}
}
