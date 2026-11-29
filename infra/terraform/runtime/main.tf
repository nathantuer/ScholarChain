# Inputs, read through terraform_remote_state with the local backend, read-only: `network`
# (private application subnets, the `services` and `neptune-client` security groups, the Cloud
# Map services, the interface-endpoint flag), `identity` (the shared execution role, the six
# task roles, the API-key-hash secret ARN, the data-store names its policies are scoped to),
# `base` (the run bucket) and `neptune` (cluster endpoint and port, Phase 13 M1). All four must be
# applied first (PLANNING.md section 3). No remote state sets `defaults`: a missing dependency
# fails the plan.

data "terraform_remote_state" "base" {
  backend = "local"

  config = {
    path = var.base_state_path
  }
}

data "terraform_remote_state" "neptune" {
  backend = "local"

  config = {
    path = var.neptune_state_path
  }
}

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

  # --- Task environment of the services' aws backend (Phase 13 M1; SERVICES.md section 6.1) ----
  #
  # The run bucket from `base`; the prefixes, table prefix and vector bucket from identity's
  # `data_store_names` output, so the task reads exactly the stores its task-role policies name.
  bucket          = data.terraform_remote_state.base.outputs.bucket_name
  data_store      = local.identity.data_store_names
  store_root_uri  = "s3://${local.bucket}/${local.data_store.store_root_prefix}"
  graph_root_uri  = "s3://${local.bucket}/${local.data_store.graph_root_prefix}"
  neptune_enabled = data.terraform_remote_state.neptune.outputs.neptune_enabled
  neptune_port    = data.terraform_remote_state.neptune.outputs.port

  # Null-safe endpoint: `neptune` outputs a null cluster_endpoint while neptune_enabled = false,
  # and Terraform does not store a null output in state, so the attribute is then absent. try()
  # covers only that one attribute; neptune_enabled and port above are read strictly, so a missing
  # or outdated `neptune` state still fails the plan. A desired count above 0 needs the endpoint
  # (precondition in ecs.tf).
  neptune_endpoint = local.neptune_enabled ? try(data.terraform_remote_state.neptune.outputs.cluster_endpoint, null) : null

  # Every role gets the same store variables: the store section is validated as a whole (SERVICES.md
  # section 6.1). SCHOLARCHAIN_RAG_BEDROCK_* is never set: the deployed configuration has no bedrock
  # block, and setting either variable fails startup. Sorted by name. While the endpoint is null
  # the endpoint variable is left out; such tasks cannot start, and the precondition keeps their
  # desired count at 0.
  store_environment = concat(
    [
      { name = "SCHOLARCHAIN_STORE_CREDENTIALS", value = "container" },
      { name = "SCHOLARCHAIN_STORE_DYNAMODB_TABLE_PREFIX", value = local.data_store.table_prefix },
      { name = "SCHOLARCHAIN_STORE_GRAPH_ROOT", value = local.graph_root_uri },
    ],
    local.neptune_endpoint == null ? [] : [
      { name = "SCHOLARCHAIN_STORE_NEPTUNE_ENDPOINT", value = local.neptune_endpoint },
    ],
    [
      { name = "SCHOLARCHAIN_STORE_NEPTUNE_PORT", value = tostring(local.neptune_port) },
      { name = "SCHOLARCHAIN_STORE_ROOT", value = local.store_root_uri },
      { name = "SCHOLARCHAIN_STORE_VECTORS_BUCKET", value = local.data_store.vector_bucket_name },
    ],
  )
}
