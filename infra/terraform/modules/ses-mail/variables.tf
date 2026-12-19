variable "name" {
  description = "Name prefix (project-environment)."
  type        = string
}

variable "region" {
  description = "AWS region of the SES identity and SMTP endpoint."
  type        = string
}

variable "sender_email" {
  description = "Verified SES sender identity; also the notification From address."
  type        = string
}

variable "tags" {
  description = "Tags applied to created resources."
  type        = map(string)
  default     = {}
}
