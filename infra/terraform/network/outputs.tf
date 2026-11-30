# Consumed by the I12-2 roots (ECS services, production Neptune) through terraform_remote_state.

output "vpc_id" {
  description = "The base VPC (found from the base public subnet)."
  value       = local.vpc_id
}

output "app_subnet_ids" {
  description = "Private application subnets (ECS tasks, VPC link, interface endpoints), us-east-2a and us-east-2b."
  value       = aws_subnet.app[*].id
}

output "data_subnet_ids" {
  description = "Private data subnets for the production Neptune subnet group (I12-2)."
  value       = aws_subnet.data[*].id
}

output "private_route_table_id" {
  description = "Route table of all four private subnets (local route and gateway endpoints only)."
  value       = aws_route_table.private.id
}

output "s3_gateway_endpoint_id" {
  description = "S3 gateway endpoint of the private route table."
  value       = aws_vpc_endpoint.s3_gateway.id
}

output "dynamodb_gateway_endpoint_id" {
  description = "DynamoDB gateway endpoint of the private route table."
  value       = aws_vpc_endpoint.dynamodb_gateway.id
}

output "interface_endpoints_enabled" {
  description = "Whether the interface endpoints exist (ECS tasks cannot start without them)."
  value       = var.interface_endpoints_enabled
}

output "interface_endpoint_ids" {
  description = "Interface endpoint ID per service short name (empty while disabled)."
  value       = { for k, e in aws_vpc_endpoint.interface : k => e.id }
}

output "security_group_ids" {
  description = "Security groups by role. ECS tasks join `services` and `neptune_client`."
  value = {
    ingress_link   = aws_security_group.ingress_link.id
    services       = aws_security_group.services.id
    endpoints      = aws_security_group.endpoints.id
    neptune_client = aws_security_group.neptune_client.id
    neptune        = aws_security_group.neptune.id
  }
}

# Null while loader_host_enabled = false. A null output is not stored in state, so with the
# defaults this output adds no plan change (IN14-4: "No changes" against the current code) [U: from
# Terraform's documented handling of null outputs; confirmed only by the human's plan].
output "loader_host_security_group_id" {
  description = "Security group of the Session Manager loader host (root loader-host); null while loader_host_enabled = false."
  value       = one(aws_security_group.loader_host[*].id)
}

output "ingress_enabled" {
  description = "Whether the HTTP API, VPC link and Cloud Map resources exist."
  value       = var.ingress_enabled
}

output "cloud_map_namespace_id" {
  description = "Cloud Map private DNS namespace (null while ingress is disabled)."
  value       = one(aws_service_discovery_private_dns_namespace.services[*].id)
}

output "cloud_map_service_arns" {
  description = "Cloud Map service ARN per routed role; the ECS services register here (service_registries, container port 8080)."
  value       = { for k, s in aws_service_discovery_service.routed : k => s.arn }
}

output "http_api_endpoint" {
  description = "Invoke URL of the HTTP API $default stage (null while ingress is disabled)."
  value       = one(aws_apigatewayv2_api.http[*].api_endpoint)
}

output "http_api_id" {
  description = "HTTP API ID (null while ingress is disabled)."
  value       = one(aws_apigatewayv2_api.http[*].id)
}

output "public_routes" {
  description = "Route key to service role. /metrics, /healthz and /readyz are not routed."
  value       = module.naming.public_routes
}
