# Consumed by deploy.sh, rollback.sh and smoke-test.sh (I12-3) and by `observability`.

output "ecr_repository_url" {
  description = "Repository URL of the services image (push <url>:<git sha>)."
  value       = aws_ecr_repository.services.repository_url
}

output "ecr_repository_name" {
  description = "Repository name."
  value       = aws_ecr_repository.services.name
}

output "ecs_cluster_name" {
  description = "ECS cluster name."
  value       = aws_ecs_cluster.services.name
}

output "ecs_service_names" {
  description = "ECS service name per role."
  value       = { for k, s in aws_ecs_service.service : k => s.name }
}

output "task_definition_arns" {
  description = "Task definition ARN (with revision) per role, as registered by this apply."
  value       = { for k, t in aws_ecs_task_definition.service : k => t.arn }
}

output "image_tag" {
  description = "Git SHA image tag of every task definition."
  value       = var.image_tag
}

output "services_backend_ready" {
  description = "The human's confirmation (SWO-1) that the image_tag image has the aws backend and deployed configuration and that the graph run is loaded and ACTIVE; also the task-definition docker label org.scholarchain.services-backend-ready that deploy.sh checks."
  value       = var.services_backend_ready
}

output "desired_counts" {
  description = "Desired count per role as planned."
  value       = var.desired_counts
}

output "task_store_environment" {
  description = "Names and values of the non-secret SCHOLARCHAIN_STORE_* variables every task receives (Phase 13 M1). No secret: names, URIs and the endpoint host."
  value       = { for e in local.store_environment : e.name => e.value }
}

output "neptune_endpoint_set" {
  description = "Whether the tasks receive SCHOLARCHAIN_STORE_NEPTUNE_ENDPOINT (false while neptune_enabled = false; desired counts must then stay 0)."
  value       = local.neptune_endpoint != null
}

output "service_log_group_names" {
  description = "Log group per role."
  value       = { for k, g in aws_cloudwatch_log_group.service : k => g.name }
}
