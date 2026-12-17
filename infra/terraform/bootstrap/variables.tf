variable "project" {
  type    = string
  default = "orchestrate"
}

variable "region" {
  type    = string
  default = "ap-southeast-1"
}

variable "github_repo" {
  description = "Repo GitHub duoc phep assume role qua OIDC, dang owner/repo"
  type        = string
  default     = "toannv6895/flowable-spike"
}

variable "github_allowed_refs" {
  description = "Branch duoc phep deploy qua GitHub Actions"
  type        = list(string)
  default     = ["infra", "main"]
}
