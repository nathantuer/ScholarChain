# Values for the storage configuration file of the integration stack (StorageSettingsLoader keys
# scholarchain.store.neptune.*). Empty strings while neptune_enabled = false.

output "neptune_enabled" {
  description = "Whether the billable cluster and instance are in this configuration."
  value       = var.neptune_enabled
}

output "neptune_endpoint" {
  description = "scholarchain.store.neptune.endpoint (cluster writer endpoint; reachable only inside the VPC)."
  value       = var.neptune_enabled ? aws_neptune_cluster.it[0].endpoint : ""
}

output "neptune_port" {
  description = "scholarchain.store.neptune.port"
  value       = local.neptune_port
}

output "neptune_cluster_resource_id" {
  description = "Cluster resource ID: the ArtifactRegistry store instance for NEPTUNE (STORAGE.md section 4.5) and the neptune-db resource in the IAM policies."
  value       = var.neptune_enabled ? aws_neptune_cluster.it[0].cluster_resource_id : ""
}

output "neptune_bulk_loader_role_arn" {
  description = "scholarchain.store.neptune.loader-role-arn (the iamRoleArn of every StartLoaderJob)."
  value       = aws_iam_role.neptune_bulk_loader.arn
}

output "neptune_client_security_group_id" {
  description = "Security group for the in-VPC client (README, neptune-it, In-VPC client: TODO)."
  value       = aws_security_group.neptune_client.id
}

output "private_subnet_ids" {
  description = "The two private subnets of the Neptune subnet group."
  value       = aws_subnet.neptune_private[*].id
}
