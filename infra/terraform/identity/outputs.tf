# Consumed by the I12-2 roots (ECS task definitions, Step Functions) through
# terraform_remote_state, and by deploy.sh (I12-3).

output "task_execution_role_arn" {
  description = "ECS task-execution role (all six task definitions)."
  value       = aws_iam_role.task_execution.arn
}

output "task_role_arns" {
  description = "ECS task role ARN per service role."
  value       = { for k, r in aws_iam_role.task : k => r.arn }
}

output "task_role_names" {
  description = "ECS task role name per service role."
  value       = { for k, r in aws_iam_role.task : k => r.name }
}

output "step_functions_role_arn" {
  description = "Role of the bounded-pipeline state machine (I12-2)."
  value       = aws_iam_role.step_functions.arn
}

output "deployment_role_arn" {
  description = "Deployment-execution role (assumed by the human for deploy.sh and rollback.sh)."
  value       = aws_iam_role.deployment.arn
}

output "api_key_hashes_secret_arn" {
  description = "ARN of the API-key-hash secret (container only; the human sets the value). Task definitions reference it by this ARN."
  value       = aws_secretsmanager_secret.api_key_hashes.arn
}

output "neptune_grant_enabled" {
  description = "Whether the Neptune ReadDataViaQuery grant is in the task policies (needs neptune_cluster_resource_id)."
  value       = var.neptune_cluster_resource_id != null
}

output "model_invoke_enabled" {
  description = "Whether the query-api and query-worker task roles may invoke the approved generation models (generation_model_arns only)."
  value       = var.model_invoke_enabled
}

output "query_embedding_enabled" {
  description = "Whether the query-api and query-worker task roles may invoke the Titan V2 query-embedding model (M5)."
  value       = var.query_embedding_enabled
}

output "data_store_names" {
  description = "The data store names this root's policies are scoped to (must equal the names the data roots create)."
  value = {
    table_prefix       = local.table_prefix
    vector_bucket_name = local.vector_bucket_name
    production_indexes = var.production_index_names
    store_root_prefix  = var.store_root_prefix
    graph_root_prefix  = var.graph_root_prefix
  }
}

# Reused roles from `base` (not duplicated), passed through for the EMR root of I12-2.

output "emr_service_role_arn" {
  description = "Reused EMR service role (base)."
  value       = data.terraform_remote_state.base.outputs.emr_service_role_arn
}

output "emr_instance_profile_arn" {
  description = "Reused EMR EC2 instance profile (base)."
  value       = data.terraform_remote_state.base.outputs.emr_instance_profile_arn
}
