# IAM for the production Neptune cluster (STORAGE.md section 3.8; the same design as neptune-it).
#
# 1. Bulk-loader role, assumed by Neptune (attached through iam_roles): S3 read and list only, on
#    the graph root prefix of the base bucket. Neptune reaches S3 through the S3 gateway endpoint
#    of the `network` private route table (its policy admits the base bucket), and the `neptune`
#    security group's only egress is TCP 443 to the S3 prefix list.
# 2. Loader data-plane policy on the `data` loader role, only while the cluster exists AND the
#    loader role exists: StartLoaderJob, GetLoaderJobStatus, ListLoaderJobs, ReadDataViaQuery
#    (openCypher). The runtime's read-only grant is in `identity` (task roles,
#    neptune_cluster_resource_id).
#
# Never granted (section 3.8): WriteDataViaQuery, DeleteDataViaQuery, CancelQuery, ResetDatabase,
# CancelLoaderJob. neptune-db:connect is not granted (section 14 item 6 [U]).

data "aws_iam_policy_document" "bulk_loader_trust" {
  statement {
    sid     = "NeptuneAssumesForBulkLoad"
    effect  = "Allow"
    actions = ["sts:AssumeRole"]

    # Neptune assumes roles through the RDS service principal [U] (as neptune-it).
    principals {
      type        = "Service"
      identifiers = ["rds.amazonaws.com"]
    }

    condition {
      test     = "StringEquals"
      variable = "aws:SourceAccount"
      values   = [local.account_id]
    }
  }
}

resource "aws_iam_role" "bulk_loader" {
  name                 = "${module.naming.name_prefix}-neptune-bulk-loader"
  description          = "Assumed by Neptune for the bulk loader; S3 read and list of the graph root only"
  assume_role_policy   = data.aws_iam_policy_document.bulk_loader_trust.json
  max_session_duration = 3600
}

data "aws_iam_policy_document" "bulk_loader" {
  statement {
    sid       = "ListGraphPrefix"
    effect    = "Allow"
    actions   = ["s3:ListBucket"]
    resources = [local.bucket_arn]

    condition {
      test     = "StringLike"
      variable = "s3:prefix"
      values   = ["${local.graph_root_prefix}/*"]
    }
  }

  statement {
    sid       = "ReadGraphLoadFiles"
    effect    = "Allow"
    actions   = ["s3:GetObject"]
    resources = ["${local.bucket_arn}/${local.graph_root_prefix}/*"]
  }
}

resource "aws_iam_role_policy" "bulk_loader" {
  name   = "neptune-bulk-loader-s3-read"
  role   = aws_iam_role.bulk_loader.id
  policy = data.aws_iam_policy_document.bulk_loader.json
}

locals {
  neptune_db_arn       = var.neptune_enabled ? "arn:${local.partition}:neptune-db:${local.region}:${local.account_id}:${aws_neptune_cluster.main[0].cluster_resource_id}/*" : ""
  loader_grant_enabled = var.neptune_enabled && local.loader_role_name != null
}

data "aws_iam_policy_document" "loader_data_plane" {
  count = local.loader_grant_enabled ? 1 : 0

  statement {
    sid    = "BulkLoad"
    effect = "Allow"
    actions = [
      "neptune-db:StartLoaderJob",
      "neptune-db:GetLoaderJobStatus",
      "neptune-db:ListLoaderJobs",
    ]
    resources = [local.neptune_db_arn]
  }

  statement {
    sid       = "ReadOpenCypher"
    effect    = "Allow"
    actions   = ["neptune-db:ReadDataViaQuery"]
    resources = [local.neptune_db_arn]

    condition {
      test     = "StringEqualsIgnoreCase"
      variable = "neptune-db:QueryLanguage"
      values   = ["opencypher"]
    }
  }
}

resource "aws_iam_role_policy" "loader_data_plane" {
  count = local.loader_grant_enabled ? 1 : 0

  name   = "neptune-data-plane-loader"
  role   = local.loader_role_name
  policy = data.aws_iam_policy_document.loader_data_plane[0].json
}
