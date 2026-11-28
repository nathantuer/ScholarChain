output "cluster_id" {
  description = "EMR cluster ID (input of scripts/emr-run-status.sh and of the bounded-pipeline state machine)."
  value       = aws_emr_cluster.graph_run.id
}

output "stage" {
  description = "Pipeline stage of this cluster (graph or hadoop)."
  value       = var.stage
}

output "bucket_name" {
  description = "Run bucket (input of scripts/emr-fetch-results.sh)."
  value       = local.bucket
}

output "graph_root" {
  description = "GraphRun --graph-root of this run (null for stage hadoop)."
  value       = local.is_graph ? local.graph_root : null
}

output "log_uri" {
  description = "EMR log URI; step logs are under <log_uri><cluster_id>/steps/<step_id>/."
  value       = "s3://${local.bucket}/emr-logs/"
}

output "spark_submit_args" {
  description = "The exact graph-stage step command (null for stage hadoop)."
  value       = local.is_graph ? local.graph_step_args : null
}

output "step_args" {
  description = "Every step of this cluster in order (name and exact command), for review against the approval request."
  value       = local.steps
}

output "managed_scaling" {
  description = "Managed scaling limits in core instances (null while managed_scaling_enabled = false)."
  value       = var.managed_scaling_enabled ? { minimum = var.core_instance_count, maximum = var.managed_scaling_max_units } : null
}
