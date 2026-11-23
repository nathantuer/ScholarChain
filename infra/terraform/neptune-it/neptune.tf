# The smallest cluster of STORAGE.md section 11 item 4: one provisioned db.t4g.medium (or
# db.t3.medium) instance, IAM database authentication on, no public endpoint, in the base VPC's
# private subnets, the bulk-loader role attached, deletion protection off, backup retention at
# the minimum (1 day), no final snapshot. Created only when neptune_enabled = true.
#
# No final snapshot (skip_final_snapshot = true): a snapshot would outlive the stack and bill for
# backup storage, and the graph is rebuilt from the Phase 6 CSV in S3 by a reload (STORAGE.md
# section 3.1). Destroying the cluster deletes its data: that is the human's data deletion
# (docs/agents.md section 5), done only at the end of an approved window.

resource "aws_neptune_cluster" "it" {
  count = var.neptune_enabled ? 1 : 0

  cluster_identifier = "scholarchain-neptune-it"
  engine             = "neptune"
  engine_version     = var.engine_version
  port               = local.neptune_port

  neptune_subnet_group_name = aws_neptune_subnet_group.it.name
  vpc_security_group_ids    = [aws_security_group.neptune.id]

  iam_database_authentication_enabled = true
  iam_roles                           = [aws_iam_role.neptune_bulk_loader.arn]

  storage_encrypted       = true # AWS managed key (aws/rds); no customer KMS key
  deletion_protection     = false
  backup_retention_period = 1
  skip_final_snapshot     = true
  copy_tags_to_snapshot   = true
  apply_immediately       = true

  tags = merge(local.stop_by_tag, {
    Name = "scholarchain-neptune-it"
  })

  lifecycle {
    precondition {
      condition     = var.stop_by_utc != ""
      error_message = "neptune_enabled = true needs stop_by_utc: the approved stop time of the test window (B-25)."
    }

    precondition {
      condition     = var.engine_version != null
      error_message = "neptune_enabled = true needs an exact engine_version (see its description)."
    }
  }
}

resource "aws_neptune_cluster_instance" "it" {
  count = var.neptune_enabled ? 1 : 0

  identifier         = "scholarchain-neptune-it-1"
  cluster_identifier = aws_neptune_cluster.it[0].id
  engine             = "neptune"
  engine_version     = var.engine_version
  instance_class     = var.instance_class

  publicly_accessible        = false
  auto_minor_version_upgrade = false
  apply_immediately          = true

  tags = merge(local.stop_by_tag, {
    Name = "scholarchain-neptune-it-1"
  })
}
