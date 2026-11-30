# Security groups chained by role (README category 2; I12-1 item 2):
#
#   ingress-link  --8080-->  services  --443-->  endpoints (interface endpoints)
#                                       --443-->  S3 and DynamoDB gateway prefix lists
#   neptune-client --8182-->  neptune (production cluster, I12-2)
#   neptune        --443-->  S3 gateway prefix list (bulk loader)
#   loader-host    --443-->  endpoints (ssm, ssmmessages, ec2messages; only with
#                            loader_host_enabled, IN14-4, README section 14.5 option D)
#
# The ECS tasks (I12-2) are placed in BOTH `services` and `neptune-client`; any other approved
# Neptune client joins `neptune-client` only. The Session Manager loader host (root
# `loader-host`) joins `loader-host` and `neptune-client`. No rule names a CIDR block, so there is no
# 0.0.0.0/0 ingress or egress anywhere in this root. Rules are separate resources (no inline
# blocks), so Terraform removes the default allow-all egress rule of each group at creation and
# no group has any rule not listed here.

resource "aws_security_group" "ingress_link" {
  name_prefix            = "${local.name_prefix}-ingress-link-"
  description            = "API Gateway VPC link ENIs; no inbound, 8080 to services only"
  vpc_id                 = local.vpc_id
  revoke_rules_on_delete = true

  tags = {
    Name = "${local.name_prefix}-ingress-link"
  }

  lifecycle {
    create_before_destroy = true
  }
}

resource "aws_security_group" "services" {
  name_prefix            = "${local.name_prefix}-services-"
  description            = "ECS service tasks; 8080 only from the ingress link group"
  vpc_id                 = local.vpc_id
  revoke_rules_on_delete = true

  tags = {
    Name = "${local.name_prefix}-services"
  }

  lifecycle {
    create_before_destroy = true
  }
}

resource "aws_security_group" "endpoints" {
  name_prefix            = "${local.name_prefix}-endpoints-"
  description            = "Interface VPC endpoints; 443 only from the services group"
  vpc_id                 = local.vpc_id
  revoke_rules_on_delete = true

  tags = {
    Name = "${local.name_prefix}-endpoints"
  }

  lifecycle {
    create_before_destroy = true
  }
}

resource "aws_security_group" "neptune_client" {
  name_prefix            = "${local.name_prefix}-neptune-client-"
  description            = "Neptune clients (service tasks); no inbound, 8182 to the cluster"
  vpc_id                 = local.vpc_id
  revoke_rules_on_delete = true

  tags = {
    Name = "${local.name_prefix}-neptune-client"
  }

  lifecycle {
    create_before_destroy = true
  }
}

resource "aws_security_group" "neptune" {
  name_prefix            = "${local.name_prefix}-neptune-"
  description            = "Production Neptune cluster; 8182 only from the client group"
  vpc_id                 = local.vpc_id
  revoke_rules_on_delete = true

  tags = {
    Name = "${local.name_prefix}-neptune"
  }

  lifecycle {
    create_before_destroy = true
  }
}

# --- ingress link -----------------------------------------------------------------------------

resource "aws_vpc_security_group_egress_rule" "ingress_link_to_services" {
  security_group_id            = aws_security_group.ingress_link.id
  description                  = "HTTP to the service tasks"
  ip_protocol                  = "tcp"
  from_port                    = local.container_port
  to_port                      = local.container_port
  referenced_security_group_id = aws_security_group.services.id
}

# --- services ---------------------------------------------------------------------------------

resource "aws_vpc_security_group_ingress_rule" "services_from_ingress_link" {
  security_group_id            = aws_security_group.services.id
  description                  = "HTTP from the API Gateway VPC link only"
  ip_protocol                  = "tcp"
  from_port                    = local.container_port
  to_port                      = local.container_port
  referenced_security_group_id = aws_security_group.ingress_link.id
}

resource "aws_vpc_security_group_egress_rule" "services_to_endpoints" {
  security_group_id            = aws_security_group.services.id
  description                  = "HTTPS to the interface endpoints"
  ip_protocol                  = "tcp"
  from_port                    = local.https_port
  to_port                      = local.https_port
  referenced_security_group_id = aws_security_group.endpoints.id
}

resource "aws_vpc_security_group_egress_rule" "services_to_s3" {
  security_group_id = aws_security_group.services.id
  description       = "HTTPS to S3 through the gateway endpoint (objects, ECR layers)"
  ip_protocol       = "tcp"
  from_port         = local.https_port
  to_port           = local.https_port
  prefix_list_id    = aws_vpc_endpoint.s3_gateway.prefix_list_id
}

resource "aws_vpc_security_group_egress_rule" "services_to_dynamodb" {
  security_group_id = aws_security_group.services.id
  description       = "HTTPS to DynamoDB through the gateway endpoint"
  ip_protocol       = "tcp"
  from_port         = local.https_port
  to_port           = local.https_port
  prefix_list_id    = aws_vpc_endpoint.dynamodb_gateway.prefix_list_id
}

# --- endpoints --------------------------------------------------------------------------------

resource "aws_vpc_security_group_ingress_rule" "endpoints_from_services" {
  security_group_id            = aws_security_group.endpoints.id
  description                  = "HTTPS from the service tasks only"
  ip_protocol                  = "tcp"
  from_port                    = local.https_port
  to_port                      = local.https_port
  referenced_security_group_id = aws_security_group.services.id
}

# --- Neptune ----------------------------------------------------------------------------------

resource "aws_vpc_security_group_egress_rule" "neptune_client_to_neptune" {
  security_group_id            = aws_security_group.neptune_client.id
  description                  = "Neptune HTTPS endpoint"
  ip_protocol                  = "tcp"
  from_port                    = local.neptune_port
  to_port                      = local.neptune_port
  referenced_security_group_id = aws_security_group.neptune.id
}

resource "aws_vpc_security_group_ingress_rule" "neptune_from_client" {
  security_group_id            = aws_security_group.neptune.id
  description                  = "Neptune HTTPS endpoint from the client group only"
  ip_protocol                  = "tcp"
  from_port                    = local.neptune_port
  to_port                      = local.neptune_port
  referenced_security_group_id = aws_security_group.neptune_client.id
}

resource "aws_vpc_security_group_egress_rule" "neptune_to_s3" {
  security_group_id = aws_security_group.neptune.id
  description       = "HTTPS to S3 through the gateway endpoint (bulk loader)"
  ip_protocol       = "tcp"
  from_port         = local.https_port
  to_port           = local.https_port
  prefix_list_id    = aws_vpc_endpoint.s3_gateway.prefix_list_id
}

# --- loader host (IN14-4; README section 14.5, option D) ---------------------------------------
#
# The Session Manager loader host of root `loader-host`. NO inbound rule exists on this group: the
# SSM agent dials out to the ssm, ssmmessages and ec2messages interface endpoints, and the port
# forward to Neptune leaves through the `neptune-client` group (8182 to `neptune`). Its only egress
# is TCP 443 to the `endpoints` group: no S3 or DynamoDB prefix list, no CIDR. Everything here
# exists only with loader_host_enabled (default false), so the default plan is unchanged.

resource "aws_security_group" "loader_host" {
  count = var.loader_host_enabled ? 1 : 0

  name_prefix            = "${local.name_prefix}-loader-host-"
  description            = "SSM-only Neptune loader host; no inbound, 443 to the endpoints group only"
  vpc_id                 = local.vpc_id
  revoke_rules_on_delete = true

  tags = {
    Name = "${local.name_prefix}-loader-host"
  }

  lifecycle {
    create_before_destroy = true

    precondition {
      condition     = var.interface_endpoints_enabled && length(setsubtract(toset(["ssm", "ssmmessages", "ec2messages"]), var.interface_endpoint_services)) == 0
      error_message = "loader_host_enabled = true needs interface_endpoints_enabled = true and ssm, ssmmessages and ec2messages in interface_endpoint_services (README section 14.5, option D)."
    }
  }
}

resource "aws_vpc_security_group_egress_rule" "loader_host_to_endpoints" {
  count = var.loader_host_enabled ? 1 : 0

  security_group_id            = aws_security_group.loader_host[0].id
  description                  = "HTTPS to the interface endpoints (Session Manager)"
  ip_protocol                  = "tcp"
  from_port                    = local.https_port
  to_port                      = local.https_port
  referenced_security_group_id = aws_security_group.endpoints.id
}

resource "aws_vpc_security_group_ingress_rule" "endpoints_from_loader_host" {
  count = var.loader_host_enabled ? 1 : 0

  security_group_id            = aws_security_group.endpoints.id
  description                  = "HTTPS from the Session Manager loader host only"
  ip_protocol                  = "tcp"
  from_port                    = local.https_port
  to_port                      = local.https_port
  referenced_security_group_id = aws_security_group.loader_host[0].id
}
