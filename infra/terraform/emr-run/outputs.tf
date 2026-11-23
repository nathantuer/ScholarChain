output "cluster_id" {
  description = "EMR cluster ID (input of scripts/emr-run-status.sh)."
  value       = aws_emr_cluster.graph_run.id
}

output "bucket_name" {
  description = "Run bucket (input of scripts/emr-fetch-results.sh)."
  value       = local.bucket
}

output "graph_root" {
  description = "GraphRun --graph-root of this run."
  value       = local.graph_root
}

output "log_uri" {
  description = "EMR log URI; step logs are under <log_uri><cluster_id>/steps/<step_id>/."
  value       = "s3://${local.bucket}/emr-logs/"
}

output "spark_submit_args" {
  description = "The exact step command (for review against the approval request)."
  value       = local.step_args
}
