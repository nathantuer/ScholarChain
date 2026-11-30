# Controlled egress without a NAT gateway (H12-A6). Every runtime dependency and how the private
# subnets reach it is listed in README section 13.3. Summary:
#
#   S3, DynamoDB              gateway endpoints on the private route table (no hourly charge)
#   ECR API, ECR Docker,      interface endpoints, behind interface_endpoints_enabled (default
#   CloudWatch Logs, Secrets  false), in the application subnets, reachable only from the
#   Manager, S3 Vectors,      services security group on TCP 443
#   Bedrock runtime
#   Neptune                   inside the VPC (data subnets, I12-2); no endpoint needed
#   SSM, SSM messages,        interface endpoints for the Session Manager loader host only
#   EC2 messages              (IN14-4): allowed in interface_endpoint_services, not in the
#                             default set; with loader_host_enabled the endpoints group also
#                             admits the loader-host group on TCP 443 (security-groups.tf). The
#                             endpoints group's description is deliberately unchanged (a new
#                             description would replace the group).
#
# A data source looks up each interface endpoint service at plan time. If a service does not
# offer an endpoint in us-east-2 (for example S3 Vectors, [U] in README section 13.3), the plan
# fails at that lookup, before anything is created, instead of failing at apply.

# ---------------------------------------------------------------------------------------------
# Gateway endpoints (free)
# ---------------------------------------------------------------------------------------------

# A gateway endpoint for this route table, separate from the base endpoint (which lists its
# route table inline, so a second writer would fight it; same reasoning as neptune-it).
#
# Endpoint policy: the base run bucket (the services read semantic-context, evidence-bundle and
# graph-table objects and write large evidence bundles under the store root; the production bulk
# loader in the data subnets reads graph outputs) and the AWS-owned bucket that serves ECR image
# layers in this Region (ECR documentation, "Amazon ECR interface VPC endpoints", minimum S3
# permissions: arn:aws:s3:::prod-<region>-starport-layer-bucket/*; [U] not re-read in this
# session). Object-level limits are enforced by the role policies (identity root) and the bucket
# policy; the endpoint policy only stops these subnets from reaching any other bucket.
data "aws_iam_policy_document" "s3_gateway" {
  statement {
    sid    = "BaseRunBucket"
    effect = "Allow"
    actions = [
      "s3:GetObject",
      "s3:PutObject",
      "s3:ListBucket",
      "s3:GetBucketLocation",
    ]
    resources = [
      local.bucket_arn,
      "${local.bucket_arn}/*",
    ]

    principals {
      type        = "*"
      identifiers = ["*"]
    }
  }

  statement {
    sid       = "EcrImageLayers"
    effect    = "Allow"
    actions   = ["s3:GetObject"]
    resources = ["arn:${local.partition}:s3:::prod-${local.region}-starport-layer-bucket/*"]

    principals {
      type        = "*"
      identifiers = ["*"]
    }
  }
}

resource "aws_vpc_endpoint" "s3_gateway" {
  vpc_id            = local.vpc_id
  service_name      = "com.amazonaws.${local.region}.s3"
  vpc_endpoint_type = "Gateway"
  route_table_ids   = [aws_route_table.private.id]
  policy            = data.aws_iam_policy_document.s3_gateway.json

  tags = {
    Name = "${local.name_prefix}-s3"
  }
}

# DynamoDB: the runtime actions on the ScholarChain tables of this account only. Table-level and
# key-level limits are in the task role policies (identity root).
data "aws_iam_policy_document" "dynamodb_gateway" {
  statement {
    sid    = "ScholarChainTables"
    effect = "Allow"
    actions = [
      "dynamodb:GetItem",
      "dynamodb:PutItem",
      "dynamodb:UpdateItem",
      "dynamodb:Query",
      "dynamodb:DescribeTable",
    ]
    resources = ["arn:${local.partition}:dynamodb:${local.region}:${local.account_id}:table/scholarchain-*"]

    principals {
      type        = "*"
      identifiers = ["*"]
    }
  }
}

resource "aws_vpc_endpoint" "dynamodb_gateway" {
  vpc_id            = local.vpc_id
  service_name      = "com.amazonaws.${local.region}.dynamodb"
  vpc_endpoint_type = "Gateway"
  route_table_ids   = [aws_route_table.private.id]
  policy            = data.aws_iam_policy_document.dynamodb_gateway.json

  tags = {
    Name = "${local.name_prefix}-dynamodb"
  }
}

# ---------------------------------------------------------------------------------------------
# Interface endpoints (billable; off by default)
# ---------------------------------------------------------------------------------------------

locals {
  interface_endpoint_services = var.interface_endpoints_enabled ? var.interface_endpoint_services : toset([])
  interface_endpoint_subnets  = slice(aws_subnet.app[*].id, 0, var.interface_endpoint_az_count)
}

# Plan-time check that the endpoint service exists in us-east-2 (read-only lookup).
data "aws_vpc_endpoint_service" "interface" {
  for_each = local.interface_endpoint_services

  service_name = "com.amazonaws.${local.region}.${each.key}"
  service_type = "Interface"
}

# Endpoint policies are left at the default (full access through the endpoint). Access is limited
# by the IAM role policies (identity root) and by the endpoints security group, which admits only
# the services security group. A restrictive endpoint policy per service is a possible later
# hardening (README section 13.8).
#
# VPC-wide private DNS (review R-P12-1 m2; README section 13.3, HD-17). With
# private_dns_enabled = true, the public service names (logs, secretsmanager, ecr.api, ecr.dkr,
# bedrock-runtime, s3vectors, and sts or monitoring if added) resolve to these endpoints'
# addresses for EVERY subnet of the base VPC [U], including the live EMR public subnet and the
# neptune-it subnets, not only the application subnets. The endpoints security group admits only
# the services group (security-groups.tf), so while the endpoints exist a non-ECS caller of those
# services in the VPC (an EMR node, a neptune-it client) would have its connection dropped.
# Whether default EMR calls any of them is [U]. Operating rule: enable the interface endpoints
# only for an approved runtime window, never while an EMR run is active. No rule admits the EMR
# groups; adding one is the human's decision HD-17.
resource "aws_vpc_endpoint" "interface" {
  for_each = local.interface_endpoint_services

  vpc_id              = local.vpc_id
  service_name        = data.aws_vpc_endpoint_service.interface[each.key].service_name
  vpc_endpoint_type   = "Interface"
  subnet_ids          = local.interface_endpoint_subnets
  security_group_ids  = [aws_security_group.endpoints.id]
  private_dns_enabled = true

  tags = {
    Name = "${local.name_prefix}-${replace(each.key, ".", "-")}"
  }
}
