# Public ingress (H12-A5): API Gateway HTTP API -> VPC link -> Cloud Map -> ECS tasks.
# Everything here is behind `ingress_enabled` (default false).
#
# Design (README section 13.5; every documentation fact there is [U] in this session, because no
# documentation server was available to the agent):
# - One Cloud Map private DNS namespace in the base VPC and one Cloud Map service per ROUTED role
#   (the five roles that serve a public route; query-worker serves none). SRV records carry the
#   task port, which a private integration needs to reach an awsvpc task. The ECS services
#   (I12-2) register into these Cloud Map services (`service_registries` with the container name
#   and port 8080).
# - One VPC link in the two private application subnets, in the `ingress-link` security group.
# - One HTTP_PROXY private integration per routed role, whose integration_uri is the role's Cloud
#   Map service ARN; API Gateway discovers healthy instances itself.
# - One explicit route per public route of SERVICES.md section 2 (module naming, public_routes).
#   There is NO `$default` route and no greedy `{proxy+}` route, so `/metrics`, `/healthz`,
#   `/readyz` and every unknown path get API Gateway's own 404 and never reach a service
#   (H12-A15: `/metrics` is not publicly routed).
# - Authentication stays in the services (SERVICES.md section 5: Bearer key, SHA-256 hashes from
#   Secrets Manager). Routes use authorization_type NONE and the proxy integration forwards the
#   request headers, including Authorization, unchanged [U]; no API Gateway authorizer is added,
#   so the services stay the single authority for keys and scopes.
# - The $default stage throttles every route (variables.tf) and writes an access log without any
#   request header (so no Authorization value can be logged).

resource "aws_service_discovery_private_dns_namespace" "services" {
  count = var.ingress_enabled ? 1 : 0

  name        = module.naming.cloud_map_namespace_name
  description = "ScholarChain ${var.environment} services (private; API Gateway private integrations)"
  vpc         = local.vpc_id
}

resource "aws_service_discovery_service" "routed" {
  for_each = var.ingress_enabled ? toset(module.naming.routed_roles) : toset([])

  name        = module.naming.cloud_map_service_names[each.key]
  description = "ScholarChain ${each.key} (ECS tasks register here)"

  dns_config {
    namespace_id   = aws_service_discovery_private_dns_namespace.services[0].id
    routing_policy = "MULTIVALUE"

    dns_records {
      ttl  = 10
      type = "SRV"
    }
  }

  # ECS reports task health to Cloud Map (custom health check), so API Gateway sees only tasks
  # that ECS considers healthy.
  health_check_custom_config {}
}

resource "aws_cloudwatch_log_group" "api_access" {
  count = var.ingress_enabled ? 1 : 0

  name              = module.naming.api_access_log_group_name
  retention_in_days = var.log_retention_days
}

resource "aws_apigatewayv2_api" "http" {
  count = var.ingress_enabled ? 1 : 0

  name          = "${local.name_prefix}-http-api"
  description   = "ScholarChain ${var.environment} public API; the services authenticate every request"
  protocol_type = "HTTP"
}

resource "aws_apigatewayv2_vpc_link" "services" {
  count = var.ingress_enabled ? 1 : 0

  name               = "${local.name_prefix}-services"
  subnet_ids         = aws_subnet.app[*].id
  security_group_ids = [aws_security_group.ingress_link.id]
}

resource "aws_apigatewayv2_integration" "routed" {
  for_each = var.ingress_enabled ? toset(module.naming.routed_roles) : toset([])

  api_id                 = aws_apigatewayv2_api.http[0].id
  description            = "Private integration to ${each.key} through Cloud Map"
  integration_type       = "HTTP_PROXY"
  integration_method     = "ANY"
  connection_type        = "VPC_LINK"
  connection_id          = aws_apigatewayv2_vpc_link.services[0].id
  integration_uri        = aws_service_discovery_service.routed[each.key].arn
  payload_format_version = "1.0"
  timeout_milliseconds   = var.api_integration_timeout_ms
}

resource "aws_apigatewayv2_route" "public" {
  for_each = var.ingress_enabled ? module.naming.public_routes : {}

  api_id             = aws_apigatewayv2_api.http[0].id
  route_key          = each.key
  target             = "integrations/${aws_apigatewayv2_integration.routed[each.value].id}"
  authorization_type = "NONE"
}

resource "aws_apigatewayv2_stage" "default" {
  count = var.ingress_enabled ? 1 : 0

  api_id      = aws_apigatewayv2_api.http[0].id
  name        = "$default"
  auto_deploy = true

  default_route_settings {
    throttling_rate_limit  = var.api_throttling_rate_limit
    throttling_burst_limit = var.api_throttling_burst_limit
  }

  # No header is logged ($context fields only), so an Authorization value never reaches the log.
  access_log_settings {
    destination_arn = aws_cloudwatch_log_group.api_access[0].arn
    format = jsonencode({
      requestId          = "$context.requestId"
      requestTime        = "$context.requestTime"
      httpMethod         = "$context.httpMethod"
      routeKey           = "$context.routeKey"
      status             = "$context.status"
      responseLength     = "$context.responseLength"
      responseLatency    = "$context.responseLatency"
      integrationStatus  = "$context.integrationStatus"
      integrationLatency = "$context.integrationLatency"
      integrationError   = "$context.integrationErrorMessage"
      sourceIp           = "$context.identity.sourceIp"
    })
  }
}
