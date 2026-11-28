output "budget_enabled" {
  description = "Whether this configuration contains the ScholarChain AWS Budget."
  value       = var.budget_enabled
}

output "budget_name" {
  description = "Name of the budget (null while budget_enabled = false)."
  value       = one(aws_budgets_budget.project[*].name)
}

output "required_tags" {
  description = "The required Phase 12 tag keys, with this root's values (identical keys in every Phase 12 root)."
  value = {
    project      = "scholarchain"
    environment  = var.environment
    stack        = "foundation"
    phase        = "phase-12"
    "cost-guard" = var.cost_guard
    "owner-role" = "infra-engineer"
  }
}
