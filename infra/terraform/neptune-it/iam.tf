# IAM for Neptune (STORAGE.md section 3.8).
#
# 1. The bulk-loader role, assumed by Neptune and attached to the cluster (iam_roles): S3 read and
#    list only [V1], on the graph export prefix and the integration-test prefix (the NeptuneIT
#    fixture CSV).
# 2. Neptune data-plane statements on the storage-it roles, scoped to this cluster's resource ID
#    and created only while the cluster exists:
#    - loader (human-run StorageLoadMain and NeptuneIT): StartLoaderJob, GetLoaderJobStatus,
#      ListLoaderJobs, ReadDataViaQuery [V6];
#    - runtime (read-only): ReadDataViaQuery and GetQueryStatus [V6].
#    ReadDataViaQuery is restricted to openCypher with neptune-db:QueryLanguage. Its exact value
#    strings were not read (STORAGE.md section 14 item 7 [U]), so the comparison ignores case.
#
# Never granted (section 3.8): WriteDataViaQuery, DeleteDataViaQuery, CancelQuery, ResetDatabase,
# CancelLoaderJob. neptune-db:connect is not granted: it is not in the action list read (section
# 14 item 6 [U]); NeptuneIT shows whether it is still required.
#
# Teardown order: destroy this root before storage-it, because the data-plane policies below are
# attached to storage-it's roles.

data "aws_iam_policy_document" "neptune_bulk_loader_trust" {
  statement {
    sid     = "NeptuneAssumesForBulkLoad"
    effect  = "Allow"
    actions = ["sts:AssumeRole"]

    # Neptune assumes IAM roles through the RDS service principal (Neptune user guide,
    # bulk-load IAM role setup; not among the pages archived in aws-docs-verification.md [U]).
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

resource "aws_iam_role" "neptune_bulk_loader" {
  name                 = "scholarchain-it-neptune-bulk-loader"
  description          = "Assumed by Neptune for the bulk loader; S3 read and list only (Phase 7 integration stack)"
  assume_role_policy   = data.aws_iam_policy_document.neptune_bulk_loader_trust.json
  max_session_duration = 3600
}

data "aws_iam_policy_document" "neptune_bulk_loader" {
  statement {
    sid       = "ListLoadPrefixes"
    effect    = "Allow"
    actions   = ["s3:ListBucket"]
    resources = [local.bucket_arn]

    condition {
      test     = "StringLike"
      variable = "s3:prefix"
      values = [
        "${local.graph_root_prefix}/*",
        "${local.it_object_prefix}/*",
      ]
    }
  }

  statement {
    sid    = "ReadLoadFiles"
    effect = "Allow"
    actions = [
      "s3:GetObject",
    ]
    resources = [
      "${local.bucket_arn}/${local.graph_root_prefix}/*",
      "${local.bucket_arn}/${local.it_object_prefix}/*",
    ]
  }
}

resource "aws_iam_role_policy" "neptune_bulk_loader" {
  name   = "neptune-bulk-loader-s3-read"
  role   = aws_iam_role.neptune_bulk_loader.id
  policy = data.aws_iam_policy_document.neptune_bulk_loader.json
}

# ---------------------------------------------------------------------------------------------
# Data-plane statements on the storage-it roles (only while the cluster exists)
# ---------------------------------------------------------------------------------------------

locals {
  # arn:aws:neptune-db:<region>:<account>:<cluster resource ID>/*
  neptune_db_arn = var.neptune_enabled ? "arn:${local.partition}:neptune-db:${local.region}:${local.account_id}:${aws_neptune_cluster.it[0].cluster_resource_id}/*" : ""
}

data "aws_iam_policy_document" "neptune_loader_data_plane" {
  count = var.neptune_enabled ? 1 : 0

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

resource "aws_iam_role_policy" "storage_loader_neptune" {
  count = var.neptune_enabled ? 1 : 0

  name   = "neptune-it-data-plane-loader"
  role   = local.storage.loader_role_name
  policy = data.aws_iam_policy_document.neptune_loader_data_plane[0].json
}

data "aws_iam_policy_document" "neptune_runtime_data_plane" {
  count = var.neptune_enabled ? 1 : 0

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

  # Whether GetQueryStatus requests carry neptune-db:QueryLanguage is not stated [U]; IfExists
  # keeps the language restriction where the key is present without denying a status call that
  # lacks it.
  statement {
    sid       = "QueryStatus"
    effect    = "Allow"
    actions   = ["neptune-db:GetQueryStatus"]
    resources = [local.neptune_db_arn]

    condition {
      test     = "StringEqualsIgnoreCaseIfExists"
      variable = "neptune-db:QueryLanguage"
      values   = ["opencypher"]
    }
  }
}

resource "aws_iam_role_policy" "storage_runtime_neptune" {
  count = var.neptune_enabled ? 1 : 0

  name   = "neptune-it-data-plane-runtime-read-only"
  role   = local.storage.runtime_role_name
  policy = data.aws_iam_policy_document.neptune_runtime_data_plane[0].json
}
