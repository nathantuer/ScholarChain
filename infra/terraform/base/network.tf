# Dedicated VPC: one public subnet, an internet gateway, one route table and a free S3 gateway
# endpoint. No NAT gateway (cost). Instances get public IPv4 addresses so they reach the EMR
# service endpoints through the internet gateway; there is no inbound rule from anywhere.

resource "aws_vpc" "emr" {
  cidr_block           = var.vpc_cidr
  enable_dns_support   = true
  enable_dns_hostnames = true # required by EMR

  tags = merge(local.emr_managed_policy_tag, {
    Name = "scholarchain-emr"
  })
}

resource "aws_internet_gateway" "emr" {
  vpc_id = aws_vpc.emr.id

  tags = {
    Name = "scholarchain-emr"
  }
}

resource "aws_subnet" "emr_public" {
  vpc_id                  = aws_vpc.emr.id
  cidr_block              = var.subnet_cidr
  availability_zone       = var.availability_zone
  map_public_ip_on_launch = true

  tags = merge(local.emr_managed_policy_tag, {
    Name = "scholarchain-emr-public"
  })
}

resource "aws_route_table" "emr_public" {
  vpc_id = aws_vpc.emr.id

  tags = {
    Name = "scholarchain-emr-public"
  }
}

resource "aws_route" "emr_public_default" {
  route_table_id         = aws_route_table.emr_public.id
  destination_cidr_block = "0.0.0.0/0"
  gateway_id             = aws_internet_gateway.emr.id
}

resource "aws_route_table_association" "emr_public" {
  subnet_id      = aws_subnet.emr_public.id
  route_table_id = aws_route_table.emr_public.id
}

# Gateway endpoints have no hourly or data charge. The default (full-access) endpoint policy is
# kept on purpose (review R-I2 F12, accepted): EMR nodes fetch their packages and bootstrap
# artifacts from AWS-owned S3 buckets in the Region whose exact names are not documented as a
# stable list, so a restrictive endpoint policy could break provisioning in a way that is only
# found during a paid run. Access to the run bucket is still limited by the instance-role policy
# and the bucket policy.
resource "aws_vpc_endpoint" "s3" {
  vpc_id            = aws_vpc.emr.id
  service_name      = "com.amazonaws.${local.region}.s3"
  vpc_endpoint_type = "Gateway"
  route_table_ids   = [aws_route_table.emr_public.id]

  tags = {
    Name = "scholarchain-emr-s3"
  }
}

# ---------------------------------------------------------------------------------------------
# EMR-managed security groups
# ---------------------------------------------------------------------------------------------
#
# No inline rules: EMR adds its own primary<->core rules to these groups at cluster launch, and
# inline rule blocks would make every later plan try to remove them. Egress is one separate rule
# resource per group; no ingress rule is declared, and none from 0.0.0.0/0 exists.
# revoke_rules_on_delete lets destroy remove the cross-referencing rules EMR added.

resource "aws_security_group" "emr_primary" {
  name_prefix            = "scholarchain-emr-primary-"
  description            = "EMR-managed primary node group (ScholarChain); no inbound from the internet"
  vpc_id                 = aws_vpc.emr.id
  revoke_rules_on_delete = true

  tags = merge(local.emr_managed_policy_tag, {
    Name = "scholarchain-emr-primary"
  })

  lifecycle {
    create_before_destroy = true
  }
}

resource "aws_security_group" "emr_core" {
  name_prefix            = "scholarchain-emr-core-"
  description            = "EMR-managed core node group (ScholarChain); no inbound from the internet"
  vpc_id                 = aws_vpc.emr.id
  revoke_rules_on_delete = true

  tags = merge(local.emr_managed_policy_tag, {
    Name = "scholarchain-emr-core"
  })

  lifecycle {
    create_before_destroy = true
  }
}

resource "aws_vpc_security_group_egress_rule" "emr_primary_all" {
  security_group_id = aws_security_group.emr_primary.id
  description       = "All outbound (EMR endpoints, S3, package repositories)"
  ip_protocol       = "-1"
  cidr_ipv4         = "0.0.0.0/0"
}

resource "aws_vpc_security_group_egress_rule" "emr_core_all" {
  security_group_id = aws_security_group.emr_core.id
  description       = "All outbound (EMR endpoints, S3, package repositories)"
  ip_protocol       = "-1"
  cidr_ipv4         = "0.0.0.0/0"
}
