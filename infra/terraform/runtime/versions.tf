# Root `runtime` (Phase 12, work order I12-2, category 10; H12-A12): the services' runtime compute.
#
# - One ECR repository for the one services image: IMMUTABLE tags (Git SHA), scan on push,
#   lifecycle for old images.
# - One ECS cluster, one CloudWatch log group per service role, one Fargate task definition per
#   service role (SERVICES.md section 7: query-api, query-worker, jobs-api, evidence-api,
#   graph-api, explain-api; one image, role from SCHOLARCHAIN_SERVICE_ROLE), one ECS service per
#   role in the private application subnets, desired count 0 by default (no task runs, no charge).
# - Cloud Map registration of the five routed roles, when `network` ingress is enabled.
#
# No task can start until (a) the `network` interface endpoints are enabled (image pull, logs,
# secret), (b) the human has set the API-key-hash secret value, (c) the image exists in ECR and
# (d) the services' `aws` backend and deployed configuration exist (SWO-1). Desired counts above 0
# are refused by a precondition unless the operator confirms (d) and (a) holds (README section 14.7).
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
      stack        = "runtime"
      phase        = "phase-12"
      "cost-guard" = var.cost_guard
      "owner-role" = "infra-engineer"
    }
  }
}
