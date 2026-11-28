# Inputs, read through terraform_remote_state with the local backend, read-only: `network`
# (private application subnets, the `services` and `neptune-client` security groups, the Cloud
# Map services, the interface-endpoint flag) and `identity` (the shared execution role, the six
# task roles, the API-key-hash secret ARN). Both must be applied first (PLANNING.md section 3).

data "terraform_remote_state" "network" {
  backend = "local"

  config = {
    path = var.network_state_path
  }
}

data "terraform_remote_state" "identity" {
  backend = "local"

  config = {
    path = var.identity_state_path
  }
}

module "naming" {
  source      = "../modules/naming"
  environment = var.environment
}

locals {
  region = "us-east-2"

  network  = data.terraform_remote_state.network.outputs
  identity = data.terraform_remote_state.identity.outputs

  service_roles  = toset(module.naming.service_roles)
  container_name = "service"
  container_port = module.naming.container_port

  # The secret's value is injected by ECS at task start (execution role GetSecretValue) into the
  # variable named by the services' auth.keys-env; only the ARN is in this configuration.
  api_key_secret_arn = local.identity.api_key_hashes_secret_arn

  any_task_desired = anytrue([for v in values(var.desired_counts) : v > 0])

  # Routed roles register in Cloud Map only when `network` created the Cloud Map services
  # (ingress_enabled); query-worker serves no route and never registers.
  cloud_map_arns = local.network.cloud_map_service_arns
}
