# AWS Budget (README category 1, "Budget and cost-allocation tags where course accounts allow").
#
# Off by default (H12-A16). An AWS Budget sends alerts; it does not cap or stop spending. The
# notification addresses come only from an uncommitted variable file (variables.tf). The account
# ID is never written: AWS Budgets defaults to the caller's account.
#
# Cost of the budget itself: [U] not looked up in this session (no documentation or Pricing access
# was available to the agent; README section 12.3). The human checks the AWS Budgets pricing page
# before enabling it.

check "budget_has_recipients" {
  assert {
    condition     = !var.budget_enabled || length(var.budget_notification_emails) > 0
    error_message = "budget_enabled = true needs at least one address in budget_notification_emails (from an uncommitted variable file)."
  }
}

resource "aws_budgets_budget" "project" {
  count = var.budget_enabled ? 1 : 0

  name              = "scholarchain-${var.environment}-total"
  budget_type       = "COST"
  limit_amount      = format("%.2f", var.budget_limit_usd)
  limit_unit        = "USD"
  time_unit         = var.budget_time_unit
  time_period_start = var.budget_period_start

  dynamic "cost_filter" {
    for_each = var.budget_filter_by_project_tag ? [1] : []

    content {
      name   = "TagKeyValue"
      values = ["user:project$scholarchain"]
    }
  }

  dynamic "notification" {
    for_each = toset(var.budget_alert_thresholds_percent)

    content {
      comparison_operator        = "GREATER_THAN"
      threshold                  = notification.value
      threshold_type             = "PERCENTAGE"
      notification_type          = "ACTUAL"
      subscriber_email_addresses = var.budget_notification_emails
    }
  }

  notification {
    comparison_operator        = "GREATER_THAN"
    threshold                  = 100
    threshold_type             = "PERCENTAGE"
    notification_type          = "FORECASTED"
    subscriber_email_addresses = var.budget_notification_emails
  }
}
