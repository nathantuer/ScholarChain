# Production Neptune (H12-A9). Smallest suitable configuration: ONE provisioned instance of the
# smallest classes STORAGE.md section 11 names (db.t4g.medium, or db.t3.medium). Neptune
# Serverless was not chosen: its minimum capacity bills per NCU-hour while the cluster exists, and
# whether that minimum is below a t4g.medium is [U] (no pricing read in this session; README
# section 14.12). Engine version and class compatibility are [U] and checked by the human
# (variables.tf); the plan refuses an enabled cluster without an exact engine version.

resource "aws_neptune_subnet_group" "data" {
  name        = "${local.cluster_id}-data"
  description = "ScholarChain ${var.environment} Neptune: the two private data subnets of the network root"
  subnet_ids  = local.data_subnet_ids
}

# neptune_query_timeout in both parameter groups [U]: the parameter is documented for the cluster
# and the instance parameter groups as remembered, not re-read in this session. If an apply
# reports it unknown in one of them, remove it there in a reviewed change; the cluster value is
# the one this design relies on.
resource "aws_neptune_cluster_parameter_group" "cluster" {
  name        = "${local.cluster_id}-cluster"
  family      = var.parameter_group_family
  description = "ScholarChain ${var.environment} Neptune cluster parameters (query timeout)"

  parameter {
    name  = "neptune_query_timeout"
    value = tostring(var.query_timeout_ms)
  }
}

resource "aws_neptune_parameter_group" "instance" {
  name        = "${local.cluster_id}-instance"
  family      = var.parameter_group_family
  description = "ScholarChain ${var.environment} Neptune instance parameters (query timeout)"

  parameter {
    name  = "neptune_query_timeout"
    value = tostring(var.query_timeout_ms)
  }
}

resource "aws_neptune_cluster" "main" {
  count = var.neptune_enabled ? 1 : 0

  cluster_identifier = local.cluster_id
  engine             = "neptune"
  engine_version     = var.engine_version
  port               = local.neptune_port

  neptune_subnet_group_name            = aws_neptune_subnet_group.data.name
  neptune_cluster_parameter_group_name = aws_neptune_cluster_parameter_group.cluster.name
  vpc_security_group_ids               = [local.neptune_sg_id]

  iam_database_authentication_enabled = true
  iam_roles                           = [aws_iam_role.bulk_loader.arn]

  storage_encrypted         = true # AWS managed key (aws/rds); no customer KMS key (H12-A7)
  deletion_protection       = var.stateful_protection_enabled
  backup_retention_period   = var.backup_retention_days
  skip_final_snapshot       = !var.stateful_protection_enabled
  final_snapshot_identifier = var.stateful_protection_enabled ? local.final_snapshot_id : null
  copy_tags_to_snapshot     = true
  apply_immediately         = true

  tags = merge(local.stop_by_tag, {
    Name = local.cluster_id
  })

  lifecycle {
    precondition {
      condition     = var.engine_version != null
      error_message = "neptune_enabled = true needs an exact engine_version (see its description)."
    }

    precondition {
      condition     = local.persistent || var.stop_by_utc != ""
      error_message = "neptune_enabled = true needs stop_by_utc (the approved stop time of the window) unless cost_guard = persistent."
    }

    precondition {
      condition     = !local.persistent || var.stateful_protection_enabled
      error_message = "cost_guard = persistent requires stateful_protection_enabled = true (deletion protection and a final snapshot)."
    }
  }
}

resource "aws_neptune_cluster_instance" "main" {
  count = var.neptune_enabled ? 1 : 0

  identifier                   = "${local.cluster_id}-1"
  cluster_identifier           = aws_neptune_cluster.main[0].id
  engine                       = "neptune"
  engine_version               = var.engine_version
  instance_class               = var.instance_class
  neptune_parameter_group_name = aws_neptune_parameter_group.instance.name

  publicly_accessible        = false
  auto_minor_version_upgrade = false
  apply_immediately          = true

  tags = merge(local.stop_by_tag, {
    Name = "${local.cluster_id}-1"
  })
}
