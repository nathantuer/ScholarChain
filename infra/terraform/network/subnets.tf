# Private application and data subnets in two AZs (H12-A4), and one private route table.
#
# Choice (I12-1 item 2, "align with or reuse the neptune-it private data subnets"): the
# production data subnets are NEW blocks (10.42.48.0/24, 10.42.49.0/24), not the neptune-it
# blocks (10.42.16.0/24, 10.42.17.0/24). Reasons: neptune-it is a disposable integration-test
# root (cost-guard destroy-after-test) whose teardown would remove anything placed in its subnets,
# and H12-A10 keeps integration-test resources separate from production ones. No block overlaps
# another, so there is no overlapping duplicate (README section 13.2). neptune-it is unchanged.
#
# No subnet maps public IPs, and the route table has only the implicit local route plus the two
# gateway endpoint routes: no internet gateway route and no NAT gateway (H12-A6). No public subnet
# is added: the HTTP API is a regional AWS endpoint and reaches the services through the VPC link,
# whose network interfaces sit in the private application subnets.

resource "aws_subnet" "app" {
  count = 2

  vpc_id                  = local.vpc_id
  cidr_block              = var.app_subnet_cidrs[count.index]
  availability_zone       = var.availability_zones[count.index]
  map_public_ip_on_launch = false

  tags = {
    Name = "${local.name_prefix}-app-${var.availability_zones[count.index]}"
    tier = "app"
  }

  lifecycle {
    precondition {
      condition     = data.aws_vpc.base.cidr_block == local.expected_vpc_cidr
      error_message = "The base VPC CIDR is not 10.42.0.0/16; the CIDR plan of this root does not apply. Stop and ask infra-engineer."
    }
  }
}

resource "aws_subnet" "data" {
  count = 2

  vpc_id                  = local.vpc_id
  cidr_block              = var.data_subnet_cidrs[count.index]
  availability_zone       = var.availability_zones[count.index]
  map_public_ip_on_launch = false

  tags = {
    Name = "${local.name_prefix}-data-${var.availability_zones[count.index]}"
    tier = "data"
  }

  lifecycle {
    precondition {
      condition     = length(setintersection(toset(var.app_subnet_cidrs), toset(var.data_subnet_cidrs))) == 0
      error_message = "app_subnet_cidrs and data_subnet_cidrs must not share a block."
    }
  }
}

resource "aws_route_table" "private" {
  vpc_id = local.vpc_id

  tags = {
    Name = "${local.name_prefix}-private"
  }
}

resource "aws_route_table_association" "app" {
  count = 2

  subnet_id      = aws_subnet.app[count.index].id
  route_table_id = aws_route_table.private.id
}

resource "aws_route_table_association" "data" {
  count = 2

  subnet_id      = aws_subnet.data[count.index].id
  route_table_id = aws_route_table.private.id
}
