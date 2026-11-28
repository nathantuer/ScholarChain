variable "environment" {
  description = "Environment name (default course). Goes into the `environment` tag."
  type        = string
  default     = "course"

  validation {
    condition     = can(regex("^[a-z][a-z0-9]{1,15}$", var.environment))
    error_message = "environment must be 2-16 lower-case letters or digits, starting with a letter."
  }
}

variable "cost_guard" {
  description = "Value of the `cost-guard` tag: how the environment is cleaned up (course: destroy-after-course)."
  type        = string
  default     = "destroy-after-course"

  validation {
    condition     = contains(["destroy-after-course", "destroy-after-test", "persistent"], var.cost_guard)
    error_message = "cost_guard must be destroy-after-course, destroy-after-test or persistent."
  }
}

variable "budget_enabled" {
  description = <<-EOT
    Create the ScholarChain AWS Budget. Default false (H12-A16): the account may already have a
    budget (README section 2 names a $25 monthly account budget from Phase 6 report I1), and a
    second one duplicates the alerts. Set true only after the human has checked the account's
    existing budgets in an approved read-only session (`aws budgets describe-budgets --account-id
    <id>`) and decided that this one is wanted. A budget alerts; it never stops spending.
  EOT
  type        = bool
  default     = false
  nullable    = false
}

variable "budget_limit_usd" {
  description = "Budget limit in USD (H12-A16: $25 for the whole project, including spend before and after Phase 12)."
  type        = number
  default     = 25

  validation {
    condition     = var.budget_limit_usd > 0 && var.budget_limit_usd <= 100
    error_message = "budget_limit_usd must be above 0 and at most 100."
  }
}

variable "budget_time_unit" {
  description = <<-EOT
    Budget period. ANNUALLY (default) approximates H12-A16's project total: one period that covers
    the course, starting at budget_period_start. MONTHLY resets every month and does not count
    earlier spend.
  EOT
  type        = string
  default     = "ANNUALLY"

  validation {
    condition     = contains(["MONTHLY", "QUARTERLY", "ANNUALLY"], var.budget_time_unit)
    error_message = "budget_time_unit must be MONTHLY, QUARTERLY or ANNUALLY."
  }
}

variable "budget_period_start" {
  description = "Start of the budget period, `YYYY-MM-DD_00:00` (AWS Budgets format). Null: AWS uses the start of the current period. Set it to the first day of the project's first spend so earlier spend counts (H12-A16)."
  type        = string
  default     = null

  validation {
    condition     = var.budget_period_start == null || can(regex("^[0-9]{4}-[0-9]{2}-01_00:00$", var.budget_period_start))
    error_message = "budget_period_start must be null or the first day of a month as YYYY-MM-01_00:00."
  }
}

variable "budget_filter_by_project_tag" {
  description = <<-EOT
    Restrict the budget to costs tagged project=scholarchain. Requires the human to activate
    `project` as a cost-allocation tag first (README section 12.2); untagged costs (for example
    some data transfer and the Phase 6 spend before activation) are then NOT counted. Default false:
    the budget counts every cost of the account, which is the safer reading of a $25 total.
  EOT
  type        = bool
  default     = false
  nullable    = false
}

variable "budget_notification_emails" {
  description = <<-EOT
    Addresses that receive the budget alerts. Personal data: supply it only from an uncommitted
    variable file kept outside the repository (environments/course.tfvars.example explains), never
    in a committed file. Marked sensitive, so plans print `(sensitive value)` instead of the
    addresses. Required (at least one) when budget_enabled.
  EOT
  type        = list(string)
  default     = []
  sensitive   = true
  nullable    = false

  validation {
    condition     = alltrue([for e in var.budget_notification_emails : can(regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$", e))])
    error_message = "budget_notification_emails entries must be e-mail addresses."
  }
}

variable "budget_alert_thresholds_percent" {
  description = "Actual-spend alert thresholds in percent of the limit. A forecast alert at 100 percent is always added."
  type        = list(number)
  default     = [40, 60, 80, 100]

  validation {
    condition     = length(var.budget_alert_thresholds_percent) >= 1 && length(var.budget_alert_thresholds_percent) <= 9 && alltrue([for t in var.budget_alert_thresholds_percent : t > 0 && t <= 200])
    error_message = "budget_alert_thresholds_percent must hold 1-9 values in (0, 200]."
  }
}
