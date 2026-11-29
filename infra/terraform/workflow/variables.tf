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

variable "identity_state_path" {
  description = "Path of the `identity` root's local state, read-only (Step Functions role)."
  type        = string
  default     = "../identity/terraform.tfstate"
}

variable "max_execution_seconds" {
  description = <<-EOT
    State machine TimeoutSeconds. Default 7,200 s: above the worst case of one EMR stage run
    (provisioning, about 15 minutes [U], plus the bounded steps: graph 2,820 s; hadoop
    2 x (fetch + 30) + 130 + 2,820 s, 3,610 s with the default fetch bound). A timeout ends only
    the watch, never the cluster; the cluster stays bounded by its own step timeouts and idle
    auto-termination.
  EOT
  type        = number
  default     = 7200

  validation {
    condition     = var.max_execution_seconds >= 600 && var.max_execution_seconds <= 10800 && floor(var.max_execution_seconds) == var.max_execution_seconds
    error_message = "max_execution_seconds must be a whole number between 600 and 10800."
  }
}

variable "poll_seconds" {
  description = "Wait between two DescribeStep polls (bounds the state transitions: about 3 per poll)."
  type        = number
  default     = 60

  validation {
    condition     = var.poll_seconds >= 30 && var.poll_seconds <= 300 && floor(var.poll_seconds) == var.poll_seconds
    error_message = "poll_seconds must be a whole number between 30 and 300."
  }
}

variable "log_retention_days" {
  description = "Retention of the state machine log group."
  type        = number
  default     = 14

  validation {
    condition     = contains([1, 3, 5, 7, 14, 30, 60, 90], var.log_retention_days)
    error_message = "log_retention_days must be one of 1, 3, 5, 7, 14, 30, 60, 90."
  }
}

variable "embedding_queue_visibility_timeout_seconds" {
  description = "Default visibility timeout of the embedding queue. SqsWorkQueue sets its own VisibilityTimeout on every ReceiveMessage (SqsQueueSettings default 900 s, heartbeat every 300 s; STORAGE.md section 16.4, St13-1), so this value applies only to a receive that sets none; 900 s by default to match (Phase 13; was 300 s) [the batch duration is not measured]."
  type        = number
  default     = 900

  validation {
    condition     = var.embedding_queue_visibility_timeout_seconds >= 30 && var.embedding_queue_visibility_timeout_seconds <= 3600
    error_message = "embedding_queue_visibility_timeout_seconds must be between 30 and 3600."
  }
}

variable "embedding_max_receives" {
  description = "maxReceiveCount of the redrive policy: a batch received this many times goes to the dead-letter queue. 3 = PlanBounds maxReceives (STORAGE.md section 16.3)."
  type        = number
  default     = 3

  validation {
    condition     = var.embedding_max_receives >= 1 && var.embedding_max_receives <= 10
    error_message = "embedding_max_receives must be between 1 and 10."
  }
}
