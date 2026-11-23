variable "base_state_path" {
  description = "Path of the `base` root's local state (VPC through the subnet ID, bucket name), read-only."
  type        = string
  default     = "../base/terraform.tfstate"
}

variable "storage_it_state_path" {
  description = "Path of the `storage-it` root's local state (loader and runtime role names, graph and test prefixes), read-only. storage-it must be applied first (STORAGE.md section 11: Neptune last)."
  type        = string
  default     = "../storage-it/terraform.tfstate"
}

variable "neptune_enabled" {
  description = <<-EOT
    Create the billable Neptune cluster and its one instance. Default false: nothing billable is
    created. Set true only inside an approved test window (B-25), together with stop_by_utc and
    engine_version; set it back to false (or destroy the root) at the end of the window.
  EOT
  type        = bool
  default     = false
}

variable "stop_by_utc" {
  description = "Approved stop time of the test window, ISO-8601 UTC (for example 2026-12-01T19:00:00Z). Required when neptune_enabled; recorded as the cost-guard-stop-by tag on the cluster and instance. Terraform does not stop anything at this time: the human destroys."
  type        = string
  default     = ""

  validation {
    condition     = var.stop_by_utc == "" || can(regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z$", var.stop_by_utc))
    error_message = "stop_by_utc must be empty or an ISO-8601 UTC time such as 2026-12-01T19:00:00Z."
  }
}

variable "engine_version" {
  description = <<-EOT
    Exact Neptune engine version (for example a 1.4.x release). No default: the human picks a
    version that supports the instance class and openCypher with IAM auth, after the read-only
    check `aws neptune describe-orderable-db-instance-options --engine neptune
    --db-instance-class <class> --region us-east-2` (STORAGE.md section 14: not verified here).
    Required when neptune_enabled.
  EOT
  type        = string
  default     = null
}

variable "instance_class" {
  description = "Instance class of the single Neptune instance: the smallest provisioned classes named in STORAGE.md section 11 (also the free-trial classes [V10])."
  type        = string
  default     = "db.t4g.medium"

  validation {
    condition     = contains(["db.t4g.medium", "db.t3.medium"], var.instance_class)
    error_message = "instance_class must be db.t4g.medium or db.t3.medium (STORAGE.md section 11)."
  }
}

variable "private_subnet_cidrs" {
  description = "Two CIDR blocks inside the base VPC (10.42.0.0/16) for the private Neptune subnets. A Neptune subnet group needs subnets in at least two Availability Zones; base has one public subnet (10.42.0.0/24)."
  type        = list(string)
  default     = ["10.42.16.0/24", "10.42.17.0/24"]

  validation {
    condition     = length(var.private_subnet_cidrs) == 2 && alltrue([for c in var.private_subnet_cidrs : can(cidrnetmask(c))])
    error_message = "private_subnet_cidrs must be exactly two IPv4 CIDR blocks."
  }
}

variable "private_subnet_azs" {
  description = "Availability Zones of the two private subnets (two different us-east-2 zones)."
  type        = list(string)
  default     = ["us-east-2a", "us-east-2b"]

  validation {
    condition     = length(var.private_subnet_azs) == 2 && length(distinct(var.private_subnet_azs)) == 2 && alltrue([for z in var.private_subnet_azs : can(regex("^us-east-2[a-z]$", z))])
    error_message = "private_subnet_azs must be two different us-east-2 zones."
  }
}
