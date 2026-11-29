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
  description = "Value of the `cost-guard` tag (course: destroy-after-course; persistent environments: persistent)."
  type        = string
  default     = "destroy-after-course"

  validation {
    condition     = contains(["destroy-after-course", "destroy-after-test", "persistent"], var.cost_guard)
    error_message = "cost_guard must be destroy-after-course, destroy-after-test or persistent."
  }
}

variable "base_state_path" {
  description = "Path of the live `base` root's local state, read-only (run bucket)."
  type        = string
  default     = "../base/terraform.tfstate"
}

variable "network_state_path" {
  description = "Path of the `network` root's local state, read-only (data subnets, security groups)."
  type        = string
  default     = "../network/terraform.tfstate"
}

variable "data_state_path" {
  description = "Path of the `data` root's local state, read-only (loader role name, graph prefix)."
  type        = string
  default     = "../data/terraform.tfstate"
}

variable "neptune_enabled" {
  description = <<-EOT
    Create the billable cluster and its one instance (and the loader data-plane policy). Default
    false: nothing billable. Set true only for an approved window with stop_by_utc and
    engine_version, then back to false (README section 14.5).
  EOT
  type        = bool
  default     = false
  nullable    = false
}

variable "stop_by_utc" {
  description = "Approved stop time of the window (ISO-8601 UTC). Required when neptune_enabled, unless cost_guard = persistent. Recorded as the cost-guard-stop-by tag; Terraform stops nothing at that time, the human does."
  type        = string
  default     = ""

  validation {
    condition     = var.stop_by_utc == "" || can(regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z$", var.stop_by_utc))
    error_message = "stop_by_utc must be empty or an ISO-8601 UTC time such as 2026-12-01T19:00:00Z."
  }
}

variable "engine_version" {
  description = <<-EOT
    Exact Neptune engine version. No default (no invented value): the human picks one that offers
    the instance class, openCypher and IAM authentication, after the read-only check
    `aws neptune describe-orderable-db-instance-options --engine neptune --db-instance-class <class> --region us-east-2`
    [U]. Required when neptune_enabled. The parameter-group family is derived from it
    (1.N.x.y -> neptune1.N, H13-16).
  EOT
  type        = string
  default     = null

  validation {
    condition     = var.engine_version == null || can(regex("^1\\.[0-9]+\\.[0-9]+\\.[0-9]+$", var.engine_version))
    error_message = "engine_version must be null or an exact version such as 1.4.x.y."
  }
}

variable "parameter_group_family" {
  description = <<-EOT
    Optional cross-check of the parameter-group family (H13-16, SWO-11 m4). Null (default): the
    family is derived from engine_version (1.N.x.y -> neptune1.N; [EVID] A12-1: neptune1.4 for
    1.4.x, neptune1.5 for 1.5.x). An explicit value must equal the derived family, or the plan
    stops (precondition). The human confirms the pairing with the read-only lookup
    `aws neptune describe-db-engine-versions --engine neptune --engine-version <engine_version> --region us-east-2 --query 'DBEngineVersions[].DBParameterGroupFamily'`.
  EOT
  type        = string
  default     = null

  validation {
    condition     = var.parameter_group_family == null || can(regex("^neptune1\\.[0-9]+$", var.parameter_group_family))
    error_message = "parameter_group_family must be null or look like neptune1.N."
  }
}

variable "instance_class" {
  description = "Instance class of the single instance: the smallest provisioned classes of STORAGE.md section 11 item 4 (compatibility with the engine version is [U]; the human checks it as above)."
  type        = string
  default     = "db.t4g.medium"

  validation {
    condition     = contains(["db.t4g.medium", "db.t3.medium"], var.instance_class)
    error_message = "instance_class must be db.t4g.medium or db.t3.medium."
  }
}

variable "query_timeout_ms" {
  description = <<-EOT
    neptune_query_timeout in milliseconds, set in the instance parameter group only (H13-16)
    (STORAGE.md sections 3.6, 18.6, 18.9: the server bound for a query the client gave up on). Default 15,000: above the storage adapter's client timeout
    (scholarchain.storage.neptune.query-timeout-seconds, default 10 s), so the client reports its
    typed QUERY_BOUND_EXCEEDED first, and far below the Neptune default (120 s [U]), so an abandoned
    query cannot hold the small instance for minutes. The services' own per-call deadline is 5 s
    (SERVICES.md section 4).
  EOT
  type        = number
  default     = 15000

  validation {
    condition     = var.query_timeout_ms >= 1000 && var.query_timeout_ms <= 120000 && floor(var.query_timeout_ms) == var.query_timeout_ms
    error_message = "query_timeout_ms must be a whole number between 1000 and 120000."
  }
}

variable "stateful_protection_enabled" {
  description = <<-EOT
    Deletion protection and a final snapshot on delete (persistent environments). Default false
    for the course environment: the graph is reloadable from the Phase 6 CSV in S3 (STORAGE.md
    section 3.1), and a snapshot outlives the cluster and bills for backup storage [U]. Must be true
    when cost_guard = persistent (checked).
  EOT
  type        = bool
  default     = false
  nullable    = false
}

variable "backup_retention_days" {
  description = "Automated backup retention (1 = the minimum, course default; 7 or more for persistent environments)."
  type        = number
  default     = 1

  validation {
    condition     = var.backup_retention_days >= 1 && var.backup_retention_days <= 35 && floor(var.backup_retention_days) == var.backup_retention_days
    error_message = "backup_retention_days must be a whole number between 1 and 35."
  }
}
