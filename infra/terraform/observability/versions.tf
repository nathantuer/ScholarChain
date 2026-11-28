# Root `observability` (Phase 12, work order I12-2, category 12; H12-A15): one CloudWatch
# dashboard and a small set of alarms over the metrics AWS itself emits for the environment's
# resources (ECS, SQS, DynamoDB, Neptune, Step Functions, API Gateway, EMR). Both are behind flags
# that default to false (each bills per month [U], README section 14.12).
#
# Log groups with retention are created where their writers are defined: the six service log
# groups in `runtime`, the state machine log group in `workflow`, the HTTP API access log in
# `network`. EMR writes its logs to the run bucket (log URI emr-logs/, 30-day lifecycle expiry in
# `base`), not to CloudWatch Logs.
#
# The services' Prometheus /metrics (SERVICES.md section 9) is authenticated (`read` scope) and is
# NOT scraped by CloudWatch, and it is never routed publicly (network/ingress.tf). Metrics that need
# later application integration are listed on the dashboard and in README section 14.8.
#
# Applied only by the human (D2). Local backend (H12-A2). Exact pins (H12-A3).

terraform {
  required_version = "= 1.17.0"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "= 6.73.0"
    }
  }

  backend "local" {
    path = "terraform.tfstate"
  }
}

provider "aws" {
  region = "us-east-2"

  default_tags {
    tags = {
      project      = "scholarchain"
      environment  = var.environment
      stack        = "observability"
      phase        = "phase-12"
      "cost-guard" = var.cost_guard
      "owner-role" = "infra-engineer"
    }
  }
}
