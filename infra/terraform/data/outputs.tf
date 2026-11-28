# Values for the deployed storage configuration (StorageSettingsLoader keys) and for the roots
# `neptune` (loader role name) and `observability` (table names).

output "table_prefix" {
  description = "scholarchain.store.dynamodb.table-prefix; set the same value as identity's table_prefix (README section 14.3)."
  value       = local.table_prefix
}

output "table_names" {
  description = "The six DynamoDB table names, keyed by suffix."
  value       = { for k, t in aws_dynamodb_table.store : k => t.name }
}

output "query_session_ttl_attribute" {
  description = "TTL attribute of the QuerySession table."
  value       = "expiresAt"
}

output "stateful_protection_enabled" {
  description = "Whether PITR and deletion protection are on for the six tables."
  value       = var.stateful_protection_enabled
}

output "vector_bucket_name" {
  description = "scholarchain.store.vectors.bucket; set the same value as identity's vector_bucket_name."
  value       = aws_s3vectors_vector_bucket.store.vector_bucket_name
}

output "production_index_arns" {
  description = "ARNs of the five production indexes, keyed by index name."
  value       = { for k, i in aws_s3vectors_index.production : k => i.index_arn }
}

output "store_root" {
  description = "scholarchain.store.root"
  value       = "s3://${local.bucket}/${var.store_root_prefix}"
}

output "graph_root" {
  description = "scholarchain.store.graph-root"
  value       = "s3a://${local.bucket}/${var.graph_root_prefix}"
}

output "graph_root_prefix" {
  description = "Graph root key prefix (the root `neptune` scopes its bulk-loader role to it)."
  value       = var.graph_root_prefix
}

output "loader_role_name" {
  description = "Loader role name (null unless loader_role_enabled); the root `neptune` attaches its loader data-plane policy to it."
  value       = one(aws_iam_role.loader[*].name)
}

output "loader_role_arn" {
  description = "Loader role ARN (null unless loader_role_enabled)."
  value       = one(aws_iam_role.loader[*].arn)
}

output "embedding_ingest_role_arn" {
  description = "Embedding-ingest role ARN (null unless embedding_ingest_enabled)."
  value       = one(aws_iam_role.embedding_ingest[*].arn)
}
