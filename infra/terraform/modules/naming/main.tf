# Module `naming` (Phase 12, work order I12-1): the single source of the names that more than one
# root needs before the named resource exists. It has no provider and creates nothing; every
# output is a pure function of its inputs, so a root that uses it can compute an ARN (for example
# an IAM policy resource in `identity`) without reading the state of the root that will create the
# resource (I12-2). A root that creates one of these resources must take its name from this module,
# so the two can never disagree.
#
# Sources of the fixed lists:
# - service roles: modules/services/SERVICES.md section 7 (`query-api`, `query-worker`,
#   `jobs-api`, `evidence-api`, `graph-api`, `explain-api`; one image, role from
#   SCHOLARCHAIN_SERVICE_ROLE); `local` is the local fixture only and is never deployed.
# - routes: SERVICES.md section 2 (route table). `/healthz`, `/readyz` and `/metrics` are not
#   routed publicly (H12-A15; `/metrics` is behind the `read` scope and stays private).
# - container port: modules/services/src/main/resources/scholarchain/services/application.example.conf
#   (`http.port = 8080`).

variable "environment" {
  description = "Environment name (course, or a persistent environment such as prod). Lower-case letters and digits, 2-16 characters."
  type        = string

  validation {
    condition     = can(regex("^[a-z][a-z0-9]{1,15}$", var.environment))
    error_message = "environment must be 2-16 lower-case letters or digits, starting with a letter."
  }
}

locals {
  project     = "scholarchain"
  name_prefix = "${local.project}-${var.environment}"

  service_roles = [
    "query-api",
    "query-worker",
    "jobs-api",
    "evidence-api",
    "graph-api",
    "explain-api",
  ]

  # Every public route of SERVICES.md section 2 except the ops endpoints, mapped to the one role
  # that serves it. query-worker serves no public route.
  public_routes = {
    "POST /v1/query"                         = "query-api"
    "GET /v1/jobs/{jobId}"                   = "jobs-api"
    "GET /v1/jobs/{jobId}/result"            = "jobs-api"
    "GET /v1/evidence/{evidenceId}"          = "evidence-api"
    "GET /v1/queries/{queryId}/evidence"     = "evidence-api"
    "GET /v1/graph/nodes/{nodeId}"           = "graph-api"
    "GET /v1/graph/nodes/{nodeId}/neighbors" = "graph-api"
    "GET /v1/explain/{queryId}"              = "explain-api"
  }

  routed_roles = sort(distinct(values(local.public_routes)))

  # I12-2: course data stores (root `data`). Six tables of STORAGE.md section 4 and the five
  # production indexes of STORAGE.md section 16.6 / IndexSchemas.all (Titan Text Embeddings V2,
  # 1,024 dimensions, cosine, float32). The non-filterable key sets are copied from
  # storage-it/vectors.tf, which copies them from IndexSchemas (the single source); a change is a
  # new -v2 index name, never an edit (the settings are immutable).
  table_suffixes = [
    "run-ledger",
    "entity-link-cache",
    "query-session",
    "evidence-bundle",
    "artifact-registry",
    "researcher-metric-cache",
  ]

  common_non_filterable = [
    "chunkCount",
    "evidenceCount",
    "evidenceRef",
    "ingestRunId",
    "templateVersion",
    "textHash",
    "textS3Uri",
  ]

  production_indexes = {
    "researcher-profile-v1"        = local.common_non_filterable
    "collaboration-community-v1"   = local.common_non_filterable
    "paper-abstract-v1"            = sort(concat(local.common_non_filterable, ["venueEdgeId"]))
    "collaboration-path-v1"        = local.common_non_filterable
    "topic-institution-summary-v1" = local.common_non_filterable
  }
}

output "table_prefix" {
  description = "DynamoDB table prefix of the environment's data stores (root `data`): tables `<prefix>-<suffix>`."
  value       = local.name_prefix
}

output "table_suffixes" {
  description = "The six table-name suffixes of STORAGE.md section 4."
  value       = local.table_suffixes
}

output "vector_bucket_name" {
  description = "S3 Vectors vector bucket of the environment's five production indexes (root `data`)."
  value       = "${local.name_prefix}-vectors"
}

output "production_indexes" {
  description = "The five production index names (IndexSchemas.all) mapped to their sorted non-filterable metadata keys."
  value       = local.production_indexes
}

output "production_index_dimension" {
  description = "Dimension of the five production indexes (Titan Text Embeddings V2 default output, Phase 8)."
  value       = 1024
}

output "neptune_cluster_identifier" {
  description = "Production Neptune cluster identifier (root `neptune`)."
  value       = "${local.name_prefix}-neptune"
}

output "embedding_queue_name" {
  description = "SQS queue of the designed SqsWorkQueue (STORAGE.md section 16.4; root `workflow`; application integration is SWO-3)."
  value       = "${local.name_prefix}-embedding-ingest"
}

output "embedding_dlq_name" {
  description = "Dead-letter queue of the embedding queue (root `workflow`)."
  value       = "${local.name_prefix}-embedding-ingest-dlq"
}

output "dashboard_name" {
  description = "CloudWatch dashboard of the environment (root `observability`)."
  value       = local.name_prefix
}

output "project" {
  description = "Project tag value and name root."
  value       = local.project
}

output "name_prefix" {
  description = "Prefix of every environment-scoped name: scholarchain-<environment>."
  value       = local.name_prefix
}

output "service_roles" {
  description = "The six deployable service roles (SERVICES.md section 7)."
  value       = local.service_roles
}

output "public_routes" {
  description = "API Gateway route key to service role (SERVICES.md section 2; ops endpoints excluded)."
  value       = local.public_routes
}

output "routed_roles" {
  description = "Service roles that serve at least one public route (all but query-worker)."
  value       = local.routed_roles
}

output "container_port" {
  description = "Port every service listens on (application.example.conf http.port)."
  value       = 8080
}

output "ecr_repository_name" {
  description = "The one ECR repository of the services image (H12-A12)."
  value       = "${local.name_prefix}-services"
}

output "ecs_cluster_name" {
  description = "ECS cluster name (created by I12-2)."
  value       = local.name_prefix
}

output "ecs_service_names" {
  description = "ECS service name per role (created by I12-2)."
  value       = { for r in local.service_roles : r => "${local.name_prefix}-${r}" }
}

output "task_definition_families" {
  description = "ECS task definition family per role (created by I12-2)."
  value       = { for r in local.service_roles : r => "${local.name_prefix}-${r}" }
}

output "service_log_group_names" {
  description = "CloudWatch log group per role (created by I12-2; the execution role writes only these)."
  value       = { for r in local.service_roles : r => "/${local.project}/${var.environment}/services/${r}" }
}

output "api_access_log_group_name" {
  description = "CloudWatch log group of the HTTP API access log (created by `network` when ingress is enabled)."
  value       = "/${local.project}/${var.environment}/apigateway/http-api"
}

output "state_machine_name" {
  description = "Step Functions state machine of the bounded pipeline (root `workflow`): watches one EMR stage run (README section 14.6)."
  value       = "${local.name_prefix}-bounded-pipeline"
}

output "state_machine_log_group_name" {
  description = "CloudWatch log group of the state machine (created by I12-2)."
  value       = "/${local.project}/${var.environment}/states/bounded-pipeline"
}

output "api_key_hashes_secret_name" {
  description = "Secrets Manager secret holding the services' API key hashes (created by `identity`, value set by the human)."
  value       = "${local.project}/${var.environment}/services/api-key-hashes"
}

output "cloud_map_namespace_name" {
  description = "Cloud Map private DNS namespace of the services (created by `network` when ingress is enabled)."
  value       = "${var.environment}.${local.project}.internal"
}

output "cloud_map_service_names" {
  description = "Cloud Map service name per routed role."
  value       = { for r in local.routed_roles : r => r }
}
