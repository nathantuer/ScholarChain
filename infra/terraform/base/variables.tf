variable "availability_zone" {
  description = "Availability zone of the single public subnet. Must be in us-east-2."
  type        = string
  default     = "us-east-2a"

  validation {
    condition     = can(regex("^us-east-2[a-z]$", var.availability_zone))
    error_message = "availability_zone must be a us-east-2 zone, for example us-east-2a."
  }
}

variable "vpc_cidr" {
  description = "CIDR block of the dedicated EMR VPC."
  type        = string
  default     = "10.42.0.0/16"
}

variable "subnet_cidr" {
  description = "CIDR block of the single public subnet (inside vpc_cidr)."
  type        = string
  default     = "10.42.0.0/24"
}

variable "create_emr_cleanup_service_linked_role" {
  description = <<-EOT
    Create AWSServiceRoleForEMRCleanup in this root. Set false only if the role already exists in
    the account (an apply would otherwise fail with "has been taken"); read-only check:
    aws iam get-role --role-name AWSServiceRoleForEMRCleanup
  EOT
  type        = bool
  default     = true
}

variable "log_retention_days" {
  description = "Days after which objects under emr-logs/ expire. Nothing under spark-events/ expires (review R-P1 F1)."
  type        = number
  default     = 30

  validation {
    condition     = var.log_retention_days >= 1 && var.log_retention_days <= 365
    error_message = "log_retention_days must be between 1 and 365."
  }
}
