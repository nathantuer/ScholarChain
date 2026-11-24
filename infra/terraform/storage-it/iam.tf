# Two roles (work order I7; STORAGE.md sections 3.8, 4, 5.6):
#
# - loader: assumed by the human for StorageLoadMain and the RequiresAws integration tests
#   (S3ObjectStoreIT, DynamoDbTableIT, S3VectorsIT). Reads the Phase 6 graph outputs, writes the
#   storage-owned prefixes, writes the four loader tables, writes vectors.
# - runtime: read-only. Reads the six tables, the summary documents and evidence bundles, and
#   queries the five Phase 8 indexes.
#
# No action is `*` and no resource is `*` on any data store. No role gets a create, delete or
# administrative action on any table, vector bucket, index, bucket or object (no DeleteObject, no
# DeleteItem, no DeleteVectors, no CreateIndex, no DeleteIndex). The Neptune data-plane
# statements of both roles are attached by the separate root `neptune-it`, only while a cluster
# exists (they need the cluster resource ID).

data "aws_iam_policy_document" "assume_by_trusted" {
  statement {
    sid     = "AssumeByNamedPrincipals"
    effect  = "Allow"
    actions = ["sts:AssumeRole"]

    principals {
      type        = "AWS"
      identifiers = local.trusted_principals
    }
  }
}

# ---------------------------------------------------------------------------------------------
# Loader role
# ---------------------------------------------------------------------------------------------

resource "aws_iam_role" "loader" {
  name                 = "scholarchain-it-storage-loader"
  description          = "ScholarChain storage loader (human-run StorageLoadMain and RequiresAws ITs); Phase 7 integration stack"
  assume_role_policy   = data.aws_iam_policy_document.assume_by_trusted.json
  max_session_duration = 3600
}

data "aws_iam_policy_document" "loader" {
  # --- S3 (STORAGE.md sections 2.1-2.4) ---

  # Review R-P7 m3: s3:ListBucket on the bucket ARN without an s3:prefix condition. S3 answers a
  # GetObject or HeadObject of a missing key with 404 only when the caller has s3:ListBucket on
  # the bucket; otherwise it answers 403. A HeadObject or GetObject carries no s3:prefix key, so a
  # prefix-conditioned grant does not count, and the absent-object contract (FILE_MISSING) would
  # turn into an authorization error. This exposes key names (not contents) of the whole bucket
  # to the loader; every object-level grant below stays prefix-scoped. Whether the unconditioned
  # grant is what yields 404 for this role is [U] until the first approved RequiresAws window
  # (S3ObjectStoreIT absent-object case).
  statement {
    sid       = "ListBucketForNotFound"
    effect    = "Allow"
    actions   = ["s3:ListBucket"]
    resources = [local.bucket_arn]
  }

  # S3ManifestVerifier and the Parquet reader: streamed GetObject of every LoadFile, the load
  # manifests and _RUN_COMPLETE.json (section 2.4). HeadObject is authorized by s3:GetObject.
  statement {
    sid       = "ReadGraphOutputs"
    effect    = "Allow"
    actions   = ["s3:GetObject"]
    resources = ["${local.bucket_arn}/${var.graph_root_prefix}/*"]
  }

  # putIfAbsent (PutObject with If-None-Match: *, then HeadObject on 412) into the storage-owned
  # prefixes (section 2.2): summary documents, load reports, rejected records, run manifests,
  # oversize evidence bundles, loader logs. No DeleteObject: keys are never overwritten.
  statement {
    sid     = "PutIfAbsentStoragePrefixes"
    effect  = "Allow"
    actions = ["s3:GetObject", "s3:PutObject"]
    resources = [
      "${local.bucket_arn}/${var.store_root_prefix}/semantic-context/*",
      "${local.bucket_arn}/${var.store_root_prefix}/reports/*",
      "${local.bucket_arn}/${var.store_root_prefix}/logs/*",
    ]
  }

  # S3ObjectStoreIT (section 9): at most 8 objects under it/run-<uuid>/. Cleanup is the human's.
  statement {
    sid       = "IntegrationTestObjects"
    effect    = "Allow"
    actions   = ["s3:GetObject", "s3:PutObject"]
    resources = ["${local.bucket_arn}/${var.it_object_prefix}/*"]
  }

  # --- DynamoDB (section 4): putIdempotent (PutItem + GetItem fallback), conditional UpdateItem,
  # paged Query. No Scan, no BatchWriteItem (section 4.6), no DeleteItem. ---

  statement {
    sid    = "LoaderTables"
    effect = "Allow"
    actions = [
      "dynamodb:GetItem",
      "dynamodb:PutItem",
      "dynamodb:UpdateItem",
      "dynamodb:Query",
    ]
    resources = [for k in local.loader_write_tables : aws_dynamodb_table.store[k].arn]
  }

  # --- S3 Vectors (section 5.6): PutVectors, GetVectors (the section 5.5 fallback and the IT's
  # get) on the explicit test index ARN only. Human decision H8-7 (work order I8-2) removed the
  # five production index ARNs: in Phase 8 only the embedding-ingest role (embedding.tf) writes
  # them, and the loader's load-vectors path refuses before any AWS call. A future loader vector
  # path on those indexes needs a new reviewed grant. ---

  statement {
    sid       = "WriteVectors"
    effect    = "Allow"
    actions   = ["s3vectors:PutVectors", "s3vectors:GetVectors"]
    resources = [aws_s3vectors_index.it_test.index_arn]
  }

  # Review R-P7 m4: GetIndex behind describeIndex (expected action name, STORAGE.md section 14
  # item 26 [U]) on every index ARN of this vector bucket (<vector bucket ARN>/index/*), so that
  # describeIndex of an absent index is answered with not-found (INDEX_NOT_FOUND) rather than
  # access denied. GetIndex is read-only metadata; no write or query action uses this pattern.
  # That the pattern yields not-found for an absent index is [U] until the first approved
  # RequiresAws window (S3VectorsIT).
  statement {
    sid       = "DescribeAnyIndexInBucket"
    effect    = "Allow"
    actions   = ["s3vectors:GetIndex"]
    resources = ["${aws_s3vectors_vector_bucket.store.vector_bucket_arn}/index/*"]
  }

  # S3VectorsIT runs a filtered top-5 query on the test index only.
  statement {
    sid       = "QueryTestIndex"
    effect    = "Allow"
    actions   = ["s3vectors:QueryVectors"]
    resources = [aws_s3vectors_index.it_test.index_arn]
  }
}

resource "aws_iam_role_policy" "loader" {
  name   = "storage-loader"
  role   = aws_iam_role.loader.id
  policy = data.aws_iam_policy_document.loader.json
}

# ---------------------------------------------------------------------------------------------
# Runtime role (read-only)
# ---------------------------------------------------------------------------------------------
#
# Trust: the same named principals, so the human can exercise read paths in a test window. The
# ECS task trust for the services is added with the Phase 12/13 service infrastructure, not here.
# Open item: the runtime writes QuerySession and EvidenceBundle items and oversize bundles
# (STORAGE.md sections 4.3, 4.4); this role cannot. Their writer role is a reviewed Phase 10/12
# addition once service-engineer confirms the retention (section 4.3 open item).

resource "aws_iam_role" "runtime" {
  name                 = "scholarchain-it-storage-runtime-ro"
  description          = "ScholarChain storage runtime, read-only; Phase 7 integration stack"
  assume_role_policy   = data.aws_iam_policy_document.assume_by_trusted.json
  max_session_duration = 3600
}

data "aws_iam_policy_document" "runtime" {
  statement {
    sid     = "ReadSummaryDocumentsAndEvidence"
    effect  = "Allow"
    actions = ["s3:GetObject"]
    resources = [
      "${local.bucket_arn}/${var.store_root_prefix}/semantic-context/*",
      "${local.bucket_arn}/${var.store_root_prefix}/reports/evidence-bundles/*",
    ]
  }

  statement {
    sid       = "ReadTables"
    effect    = "Allow"
    actions   = ["dynamodb:GetItem", "dynamodb:Query"]
    resources = [for t in aws_dynamodb_table.store : t.arn]
  }

  # Section 5.6: a query with a filter or returnMetadata also needs s3vectors:GetVectors [V9].
  # Only the five Phase 8 indexes, and only when they exist.
  dynamic "statement" {
    for_each = length(aws_s3vectors_index.production) > 0 ? [1] : []

    content {
      sid       = "QueryProductionIndexes"
      effect    = "Allow"
      actions   = ["s3vectors:QueryVectors", "s3vectors:GetVectors"]
      resources = [for i in aws_s3vectors_index.production : i.index_arn]
    }
  }
}

resource "aws_iam_role_policy" "runtime" {
  name   = "storage-runtime-read-only"
  role   = aws_iam_role.runtime.id
  policy = data.aws_iam_policy_document.runtime.json
}
