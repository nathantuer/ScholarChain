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

# Parameter groups (H13-16, SWO-11 m4).
#
# - Family: derived from engine_version (1.4.x.y -> neptune1.4, 1.5.x.y -> neptune1.5; [EVID]
#   A12-1 observed exactly these pairs), so the two can no longer disagree. An explicit
#   parameter_group_family must equal the derived value (precondition).
# - neptune_query_timeout is set in the INSTANCE group only. A12-1 [EVID] found it absent from the
#   cluster-level defaults of neptune1.4 and neptune1.5; the instance-level list was not read, so
#   its presence there is [U] until the read-only lookup of README section 14.5 (the human runs it
#   before the first neptune plan, separate approval). The cluster group holds no parameter; it
#   exists so a later cluster parameter needs no group swap on the cluster.
# - Both groups exist only with neptune_enabled (they serve only the cluster and its instance, and
#   an invalid parameter then fails inside the approved window, not in an unrelated first apply).
# - A family change (engine major line) forces a new group (ForceNew). name_prefix plus
#   create_before_destroy create the new group first and repoint the cluster and instance before
#   the old group is deleted; a group still in use cannot be deleted [U]. An engine upgrade across
#   families is itself a reviewed plan: prefer changing engine_version while neptune_enabled =
#   false (nothing exists then), because Terraform cannot sequence a major-version upgrade and a
#   group swap safely on a live cluster.
resource "aws_neptune_cluster_parameter_group" "cluster" {
  count = var.neptune_enabled ? 1 : 0

  name_prefix = "${local.cluster_id}-cluster-"
  family      = local.parameter_group_family
  description = "ScholarChain ${var.environment} Neptune cluster parameters (none set; query timeout is instance-level)"

  lifecycle {
    create_before_destroy = true

    precondition {
      condition     = var.engine_version != null
      error_message = "neptune_enabled = true needs an exact engine_version; the parameter-group family is derived from it."
    }

    precondition {
      condition     = var.parameter_group_family == null || var.parameter_group_family == local.parameter_group_family
      error_message = "parameter_group_family does not match engine_version: an engine 1.N.x.y needs family neptune1.N. Leave parameter_group_family null to derive it."
    }
  }
}

resource "aws_neptune_parameter_group" "instance" {
  count = var.neptune_enabled ? 1 : 0

  name_prefix = "${local.cluster_id}-instance-"
  family      = local.parameter_group_family
  description = "ScholarChain ${var.environment} Neptune instance parameters (query timeout)"

  parameter {
    name  = "neptune_query_timeout"
    value = tostring(var.query_timeout_ms)
  }

  lifecycle {
    create_before_destroy = true

    precondition {
      condition     = var.parameter_group_family == null || var.parameter_group_family == local.parameter_group_family
      error_message = "parameter_group_family does not match engine_version: an engine 1.N.x.y needs family neptune1.N. Leave parameter_group_family null to derive it."
    }
  }
}

resource "aws_neptune_cluster" "main" {
  count = var.neptune_enabled ? 1 : 0

  cluster_identifier = local.cluster_id
  engine             = "neptune"
  engine_version     = var.engine_version
  port               = local.neptune_port

  neptune_subnet_group_name            = aws_neptune_subnet_group.data.name
  neptune_cluster_parameter_group_name = aws_neptune_cluster_parameter_group.cluster[0].name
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
  neptune_parameter_group_name = aws_neptune_parameter_group.instance[0].name

  publicly_accessible        = false
  auto_minor_version_upgrade = false
  apply_immediately          = true

  tags = merge(local.stop_by_tag, {
    Name = "${local.cluster_id}-1"
  })
}
