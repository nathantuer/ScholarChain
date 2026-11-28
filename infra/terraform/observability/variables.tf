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
  description = "Value of the `cost-guard` tag (course: destroy-after-course)."
  type        = string
  default     = "destroy-after-course"

  validation {
    condition     = contains(["destroy-after-course", "destroy-after-test", "persistent"], var.cost_guard)
    error_message = "cost_guard must be destroy-after-course, destroy-after-test or persistent."
  }
}

variable "network_state_path" {
  description = "Path of the `network` root's local state, read-only (HTTP API ID, null while ingress is disabled)."
  type        = string
  default     = "../network/terraform.tfstate"
}

variable "dashboard_enabled" {
  description = "Create the CloudWatch dashboard. Default false (a dashboard bills per month beyond the free allowance [U])."
  type        = bool
  default     = false
  nullable    = false
}

variable "alarms_enabled" {
  description = "Create the alarms of README section 14.8. Default false (each alarm bills per month [U])."
  type        = bool
  default     = false
  nullable    = false
}

variable "neptune_monitoring_enabled" {
  description = "Add the Neptune widgets and alarm (only while the `neptune` root has neptune_enabled = true)."
  type        = bool
  default     = false
  nullable    = false
}

variable "emr_cluster_id" {
  description = "Optional EMR cluster ID (j-...) of a run to watch on the dashboard (EMR metrics are per cluster; Phase 15 scale-out and scale-in). Null: no EMR widgets."
  type        = string
  default     = null

  validation {
    condition     = var.emr_cluster_id == null || can(regex("^j-[A-Z0-9]{8,20}$", var.emr_cluster_id))
    error_message = "emr_cluster_id must be null or an EMR cluster ID such as j-ABCDEF123456."
  }
}

variable "alarm_action_arns" {
  description = "ARNs notified when an alarm fires (for example an SNS topic the human created; no address is kept in this repository). Empty: alarms change state in the console only."
  type        = list(string)
  default     = []
  nullable    = false

  validation {
    condition     = alltrue([for a in var.alarm_action_arns : can(regex("^arn:aws:sns:us-east-2:[0-9]{12}:[A-Za-z0-9_-]+$", a))])
    error_message = "alarm_action_arns entries must be SNS topic ARNs in us-east-2."
  }
}

variable "api_5xx_threshold" {
  description = "HTTP API 5xx responses per 5 minutes that raise the API alarm."
  type        = number
  default     = 5

  validation {
    condition     = var.api_5xx_threshold >= 1 && var.api_5xx_threshold <= 1000
    error_message = "api_5xx_threshold must be between 1 and 1000."
  }
}
