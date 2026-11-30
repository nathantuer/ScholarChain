variable "environment" {
  description = "Environment name (default course); goes into names and the `environment` tag."
  type        = string
  default     = "course"

  validation {
    condition     = can(regex("^[a-z][a-z0-9]{1,15}$", var.environment))
    error_message = "environment must be 2-16 lower-case letters or digits, starting with a letter."
  }
}

variable "cost_guard" {
  description = "Value of the `cost-guard` tag. The loader host is never persistent."
  type        = string
  default     = "destroy-after-test"

  validation {
    condition     = contains(["destroy-after-course", "destroy-after-test"], var.cost_guard)
    error_message = "cost_guard must be destroy-after-course or destroy-after-test (the loader host is never persistent)."
  }
}

variable "network_state_path" {
  description = "Path of the `network` root's local state, read-only (application subnets, the neptune_client and loader_host security groups, the interface endpoint IDs)."
  type        = string
  default     = "../network/terraform.tfstate"
}

variable "stop_by_utc" {
  description = <<-EOT
    Approved stop time of the loader host (ISO-8601 UTC), REQUIRED (no default). Recorded as the
    cost-guard-stop-by tag. A plan-time precondition refuses a value in the past or more than 6
    hours after the plan. The precondition DOES NOT STOP ANYTHING: it only refuses a plan. The
    real stop is the self-stop (self_stop_minutes after boot) and the human teardown.
  EOT
  type        = string
  nullable    = false

  validation {
    condition     = can(regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z$", var.stop_by_utc))
    error_message = "stop_by_utc must be an ISO-8601 UTC time such as 2026-11-30T01:30:00Z."
  }
}

variable "self_stop_minutes" {
  description = <<-EOT
    Minutes after the first boot at which the instance powers itself off; with
    instance_initiated_shutdown_behavior = "terminate" this TERMINATES it (user data runs
    `shutdown -h +<minutes>` at first boot and re-arms the same absolute deadline after a reboot).
    Default 120 (2 h, IN14-4). May only be lowered (15-120).
  EOT
  type        = number
  default     = 120
  nullable    = false

  validation {
    condition     = var.self_stop_minutes >= 15 && var.self_stop_minutes <= 120 && floor(var.self_stop_minutes) == var.self_stop_minutes
    error_message = "self_stop_minutes must be a whole number between 15 and 120."
  }
}

variable "instance_type" {
  description = "Instance type: the smallest burstable types that comfortably run the SSM agent (t4g.micro default, Graviton, AL2023 arm64; t3.micro uses the x86_64 AMI). Prices [U], COSTS.md."
  type        = string
  default     = "t4g.micro"

  validation {
    condition     = contains(["t4g.micro", "t4g.small", "t3.micro"], var.instance_type)
    error_message = "instance_type must be t4g.micro, t4g.small or t3.micro."
  }
}

variable "neptune_cluster_endpoint" {
  description = <<-EOT
    Optional: the private Neptune writer endpoint (`terraform -chdir=../neptune output -raw
    cluster_endpoint`), used ONLY to fill the port_forward_command output. Null (default): the
    output keeps the placeholder <neptune endpoint>. This root does not read the `neptune` state,
    so it can be planned before or after `neptune`; the value never changes a resource.
  EOT
  type        = string
  default     = null

  validation {
    condition     = var.neptune_cluster_endpoint == null || can(regex("^[a-z0-9][a-z0-9.-]*\\.us-east-2\\.neptune\\.amazonaws\\.com$", var.neptune_cluster_endpoint))
    error_message = "neptune_cluster_endpoint must be null or a us-east-2 Neptune hostname (<cluster>.cluster-<id>.us-east-2.neptune.amazonaws.com), with no scheme and no port."
  }
}
