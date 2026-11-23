# Values for the storage configuration file of the integration stack
# (SCHOLARCHAIN_STORAGE_IT_CONFIG; keys from StorageSettingsLoader). Consumed by ../neptune-it
# through terraform_remote_state (role names and ARNs).

output "table_prefix" {
  description = "scholarchain.store.dynamodb.table-prefix"
  value       = var.table_prefix
}

output "table_names" {
  description = "The six DynamoDB table names (STORAGE.md section 4)."
  value       = { for k, t in aws_dynamodb_table.store : k => t.name }
}

output "vector_bucket_name" {
  description = "scholarchain.store.vectors.bucket"
  value       = aws_s3vectors_vector_bucket.store.vector_bucket_name
}

output "vector_index_names" {
  description = "Indexes created in the vector bucket (the test index always; the five Phase 8 indexes only when production_index_dimension is set)."
  value       = concat([aws_s3vectors_index.it_test.index_name], sort([for i in aws_s3vectors_index.production : i.index_name]))
}

output "store_root" {
  description = "scholarchain.store.root"
  value       = "s3://${local.bucket}/${var.store_root_prefix}"
}

output "graph_root" {
  description = "scholarchain.store.graph-root"
  value       = "s3a://${local.bucket}/${var.graph_root_prefix}"
}

output "bucket_name" {
  description = "The base bucket the stack's objects live in (from the base state)."
  value       = local.bucket
}

output "graph_root_prefix" {
  description = "Graph root key prefix (read by neptune-it for the bulk-loader S3 role)."
  value       = var.graph_root_prefix
}

output "it_object_prefix" {
  description = "Integration-test object prefix (read by neptune-it for the bulk-loader S3 role)."
  value       = var.it_object_prefix
}

output "loader_role_name" {
  description = "Name of the storage loader role (neptune-it attaches its Neptune data-plane policy to it)."
  value       = aws_iam_role.loader.name
}

output "loader_role_arn" {
  description = "ARN of the storage loader role; the human assumes it in the profile named by SCHOLARCHAIN_STORAGE_IT_PROFILE."
  value       = aws_iam_role.loader.arn
}

output "runtime_role_name" {
  description = "Name of the read-only runtime role (neptune-it attaches its read-only Neptune policy to it)."
  value       = aws_iam_role.runtime.name
}

output "runtime_role_arn" {
  description = "ARN of the read-only runtime role."
  value       = aws_iam_role.runtime.arn
}
