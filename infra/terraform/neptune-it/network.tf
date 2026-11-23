# Network for the cluster (STORAGE.md section 3.8: VPC only, no public endpoint [V6]).
#
# Two private subnets in the base VPC (a Neptune subnet group needs at least two Availability
# Zones), one private route table with only the implicit local route (no internet gateway route,
# no NAT gateway), and an S3 gateway endpoint on that route table for the bulk loader (a
# prerequisite of the loader [V1]; gateway endpoints have no hourly or data charge). A separate
# gateway endpoint is used instead of adding this route table to the base endpoint, because the
# base endpoint lists its route tables inline and a second writer would make every base plan try
# to remove the association.
#
# None of these resources bills by the hour.

resource "aws_subnet" "neptune_private" {
  count = 2

  vpc_id                  = local.vpc_id
  cidr_block              = var.private_subnet_cidrs[count.index]
  availability_zone       = var.private_subnet_azs[count.index]
  map_public_ip_on_launch = false

  tags = {
    Name = "scholarchain-neptune-it-private-${count.index}"
  }
}

resource "aws_route_table" "neptune_private" {
  vpc_id = local.vpc_id

  tags = {
    Name = "scholarchain-neptune-it-private"
  }
}

resource "aws_route_table_association" "neptune_private" {
  count = 2

  subnet_id      = aws_subnet.neptune_private[count.index].id
  route_table_id = aws_route_table.neptune_private.id
}

# Endpoint policy limited to reading and listing the base bucket: the bulk loader needs "S3 Read
# and List only" [V1], and nothing else in these subnets uses S3. Access is further limited by the
# bulk-loader role policy (iam.tf).
data "aws_iam_policy_document" "s3_endpoint" {
  statement {
    sid     = "ReadBaseBucketOnly"
    effect  = "Allow"
    actions = ["s3:GetObject", "s3:ListBucket", "s3:GetBucketLocation"]
    resources = [
      local.bucket_arn,
      "${local.bucket_arn}/*",
    ]

    principals {
      type        = "*"
      identifiers = ["*"]
    }
  }
}

resource "aws_vpc_endpoint" "s3_private" {
  vpc_id            = local.vpc_id
  service_name      = "com.amazonaws.${local.region}.s3"
  vpc_endpoint_type = "Gateway"
  route_table_ids   = [aws_route_table.neptune_private.id]
  policy            = data.aws_iam_policy_document.s3_endpoint.json

  tags = {
    Name = "scholarchain-neptune-it-s3"
  }
}

resource "aws_neptune_subnet_group" "it" {
  name        = "scholarchain-neptune-it"
  description = "ScholarChain Neptune integration test (private subnets, two AZs)"
  subnet_ids  = aws_subnet.neptune_private[*].id

  tags = {
    Name = "scholarchain-neptune-it"
  }
}

# ---------------------------------------------------------------------------------------------
# Security groups
# ---------------------------------------------------------------------------------------------
#
# The cluster accepts TCP 8182 only from the client security group. No CIDR ingress anywhere, and
# none from 0.0.0.0/0. The client group has no ingress at all; whatever client the human chooses
# (README, neptune-it, "In-VPC client: TODO") is placed in it.

resource "aws_security_group" "neptune" {
  name_prefix            = "scholarchain-neptune-it-"
  description            = "ScholarChain Neptune IT cluster; 8182 only from the client group"
  vpc_id                 = local.vpc_id
  revoke_rules_on_delete = true

  tags = {
    Name = "scholarchain-neptune-it"
  }

  lifecycle {
    create_before_destroy = true
  }
}

resource "aws_security_group" "neptune_client" {
  name_prefix            = "scholarchain-neptune-it-client-"
  description            = "ScholarChain Neptune IT client; no inbound"
  vpc_id                 = local.vpc_id
  revoke_rules_on_delete = true

  tags = {
    Name = "scholarchain-neptune-it-client"
  }

  lifecycle {
    create_before_destroy = true
  }
}

resource "aws_vpc_security_group_ingress_rule" "neptune_from_client" {
  security_group_id            = aws_security_group.neptune.id
  description                  = "Neptune HTTPS endpoint from the IT client group only"
  ip_protocol                  = "tcp"
  from_port                    = local.neptune_port
  to_port                      = local.neptune_port
  referenced_security_group_id = aws_security_group.neptune_client.id
}

# Bulk loader traffic to S3 through the gateway endpoint (prefix list of the endpoint). Whether
# Neptune's loader traffic is subject to the cluster security group's egress rules is not stated
# on the pages read [U]; the rule is narrow either way.
resource "aws_vpc_security_group_egress_rule" "neptune_to_s3" {
  security_group_id = aws_security_group.neptune.id
  description       = "HTTPS to S3 through the gateway endpoint (bulk loader)"
  ip_protocol       = "tcp"
  from_port         = 443
  to_port           = 443
  prefix_list_id    = aws_vpc_endpoint.s3_private.prefix_list_id
}

resource "aws_vpc_security_group_egress_rule" "client_to_neptune" {
  security_group_id            = aws_security_group.neptune_client.id
  description                  = "Neptune HTTPS endpoint"
  ip_protocol                  = "tcp"
  from_port                    = local.neptune_port
  to_port                      = local.neptune_port
  referenced_security_group_id = aws_security_group.neptune.id
}
