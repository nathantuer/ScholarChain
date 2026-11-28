output "neptune_enabled" {
  description = "Whether the billable cluster exists."
  value       = var.neptune_enabled
}

output "cluster_identifier" {
  description = "Cluster identifier (also the CloudWatch DBClusterIdentifier dimension)."
  value       = local.cluster_id
}

output "cluster_resource_id" {
  description = "Cluster resource ID (cluster-XXXX): set it as identity's neptune_cluster_resource_id after the apply, then re-plan identity (README section 13.10 step 4). Null while disabled."
  value       = one(aws_neptune_cluster.main[*].cluster_resource_id)
}

output "cluster_endpoint" {
  description = "Writer endpoint (private; reachable only from the neptune-client security group). Null while disabled."
  value       = one(aws_neptune_cluster.main[*].endpoint)
}

output "reader_endpoint" {
  description = "Reader endpoint (private). Null while disabled."
  value       = one(aws_neptune_cluster.main[*].reader_endpoint)
}

output "port" {
  description = "Neptune port."
  value       = local.neptune_port
}

output "bulk_loader_role_arn" {
  description = "IAM role Neptune assumes for bulk loads (the loader request's iamRoleArn)."
  value       = aws_iam_role.bulk_loader.arn
}

output "query_timeout_ms" {
  description = "neptune_query_timeout of both parameter groups."
  value       = var.query_timeout_ms
}
