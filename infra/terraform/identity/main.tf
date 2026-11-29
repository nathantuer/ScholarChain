# Shared inputs. `base` (live) provides the run bucket and the EMR roles, which are reused, not
# duplicated (H12-A1). Read through terraform_remote_state, local backend, read-only. Every other
# name comes from the `naming` module or from variables, so this root plans with only `base`
# applied (PLANNING.md).

data "terraform_remote_state" "base" {
  backend = "local"

  config = {
    path = var.base_state_path
  }
}

data "aws_caller_identity" "current" {}

data "aws_partition" "current" {}

module "naming" {
  source      = "../modules/naming"
  environment = var.environment
}

locals {
  account_id = data.aws_caller_identity.current.account_id
  partition  = data.aws_partition.current.partition
  region     = "us-east-2"

  bucket     = data.terraform_remote_state.base.outputs.bucket_name
  bucket_arn = "arn:${local.partition}:s3:::${local.bucket}"

  name_prefix   = module.naming.name_prefix
  service_roles = toset(module.naming.service_roles)

  # --- ARNs computed from names (the resources are created by I12-2 or storage-it) ------------

  ecr_repository_arn = "arn:${local.partition}:ecr:${local.region}:${local.account_id}:repository/${module.naming.ecr_repository_name}"
  ecs_cluster_arn    = "arn:${local.partition}:ecs:${local.region}:${local.account_id}:cluster/${module.naming.ecs_cluster_name}"
  ecs_service_arns   = [for r in module.naming.service_roles : "arn:${local.partition}:ecs:${local.region}:${local.account_id}:service/${module.naming.ecs_cluster_name}/${module.naming.ecs_service_names[r]}"]
  ecs_task_arns      = "arn:${local.partition}:ecs:${local.region}:${local.account_id}:task/${module.naming.ecs_cluster_name}/*"

  # CloudWatch Logs authorizes log-group-scoped actions and log-stream actions against
  # `log-group:<name>:*` (review R-P12-1 m5, [U]); one form for both, limited to the six service
  # log groups.
  service_log_group_arns = [for r in module.naming.service_roles : "arn:${local.partition}:logs:${local.region}:${local.account_id}:log-group:${module.naming.service_log_group_names[r]}:*"]

  # Data store names: `modules/naming` (the `data` root) unless overridden (variables.tf).
  table_prefix       = coalesce(var.table_prefix, module.naming.table_prefix)
  vector_bucket_name = coalesce(var.vector_bucket_name, module.naming.vector_bucket_name)

  table_arn = {
    for t in module.naming.table_suffixes :
    t => "arn:${local.partition}:dynamodb:${local.region}:${local.account_id}:table/${local.table_prefix}-${t}"
  }

  vector_bucket_arn = "arn:${local.partition}:s3vectors:${local.region}:${local.account_id}:bucket/${local.vector_bucket_name}"
  index_arns        = [for n in var.production_index_names : "${local.vector_bucket_arn}/index/${n}"]

  # Two separate grants since Phase 13 M5 (runtime-roles.tf): generation_model_arns behind
  # model_invoke_enabled, this ARN behind query_embedding_enabled.
  embedding_model_arn = "arn:${local.partition}:bedrock:${local.region}::foundation-model/${var.embedding_model_id}"

  neptune_db_arn = var.neptune_cluster_resource_id == null ? null : "arn:${local.partition}:neptune-db:${local.region}:${local.account_id}:${var.neptune_cluster_resource_id}/*"

  state_machine_arn = "arn:${local.partition}:states:${local.region}:${local.account_id}:stateMachine:${module.naming.state_machine_name}"

  # S3 object prefixes in the base bucket (STORAGE.md sections 2, 4.4, 16; storage-it iam.tf).
  semantic_context_objects = "${local.bucket_arn}/${var.store_root_prefix}/semantic-context/*"
  evidence_bundle_objects  = "${local.bucket_arn}/${var.store_root_prefix}/reports/evidence-bundles/*"
  graph_objects            = "${local.bucket_arn}/${var.graph_root_prefix}/*"
}
