variable "name" {
  type = string
}

variable "account_id" {
  type = string
}

variable "alb_dns_name" {
  description = "DNS cua ALB backend (origin cho /api/*)"
  type        = string
}

variable "alb_origin_protocol" {
  description = "http-only khi chua co domain/cert cho ALB; https-only khi da co"
  type        = string
  default     = "http-only"

  validation {
    condition     = contains(["http-only", "https-only"], var.alb_origin_protocol)
    error_message = "alb_origin_protocol chi nhan http-only hoac https-only."
  }
}

variable "aliases" {
  description = "Domain rieng cho CloudFront, de trong neu dung domain mac dinh"
  type        = list(string)
  default     = []
}

variable "acm_certificate_arn" {
  description = "Cert ACM o us-east-1 cho aliases; de trong neu chua co domain"
  type        = string
  default     = ""
}

variable "web_acl_id" {
  description = "ARN WAF WebACL (scope CLOUDFRONT, us-east-1); de trong neu tat"
  type        = string
  default     = ""
}

variable "price_class" {
  type    = string
  default = "PriceClass_200" # gom chau A
}

variable "force_destroy_buckets" {
  type    = bool
  default = false
}

variable "tags" {
  type    = map(string)
  default = {}
}
