# Human-assumed roles for the course data stores, each behind its own flag (default off). They
# mirror the storage-it loader and embedding-ingest roles (storage-it/iam.tf, embedding.tf;
# README sections 9.1 and 11.2), scoped to the names of this root. Separate from the runtime task
# roles (identity) and from deployment (H12-A7).
#
# No action is `*` and no resource is `*`. No create, delete or administrative action on any table,
# vector bucket, index, bucket or object: no DeleteItem, Scan, BatchWriteItem, DeleteObject,
# DeleteVectors, CreateIndex or DeleteIndex. The Neptune data-plane grant of the loader is attached
# by the root `neptune`, only while the cluster exists (it needs the cluster resource ID).

data "aws_iam_policy_document" "assume_by_trusted" {
  statement {
    sid     = "AssumeByNamedPrincipals"
    effect  = "Allow"
    actions = ["sts:AssumeRole"]

    principals {
      type        = "AWS"
      identifiers = var.trusted_principal_arns
    }
  }
}

# ---------------------------------------------------------------------------------------------
# Loader role (StorageLoadMain)
# ---------------------------------------------------------------------------------------------

resource "aws_iam_role" "loader" {
  count = var.loader_role_enabled ? 1 : 0

  name                 = "${module.naming.name_prefix}-storage-loader"
  description          = "ScholarChain ${var.environment} storage loader (human-run StorageLoadMain)"
  assume_role_policy   = data.aws_iam_policy_document.assume_by_trusted.json
  max_session_duration = 3600
}

# n2 (review R-P12-4): each policy document carries its role's count, so a disabled role reads no
# document at plan time.
data "aws_iam_policy_document" "loader" {
  count = var.loader_role_enabled ? 1 : 0

  # Unconditioned ListBucket so a missing key is 404, not 403 (review R-P7 m3; README section 9.1).
  statement {
    sid       = "ListBucketForNotFound"
    effect    = "Allow"
    actions   = ["s3:ListBucket"]
    resources = [local.bucket_arn]
  }

  statement {
    sid       = "ReadGraphOutputs"
    effect    = "Allow"
    actions   = ["s3:GetObject"]
    resources = ["${local.bucket_arn}/${var.graph_root_prefix}/*"]
  }

  # putIfAbsent into the storage-owned prefixes (STORAGE.md section 2.2). No DeleteObject.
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

  statement {
    sid    = "LoaderTables"
    effect = "Allow"
    actions = [
      "dynamodb:GetItem",
      "dynamodb:PutItem",
      "dynamodb:UpdateItem",
      "dynamodb:Query",
    ]
    resources = [for t in local.loader_write_tables : aws_dynamodb_table.store[t].arn]
  }

  # describeIndex of the five indexes (expected action GetIndex, STORAGE.md section 14 item 26
  # [U]); read-only metadata. No vector write: only the ingest role writes vectors (H8-7).
  statement {
    sid       = "DescribeIndexesInBucket"
    effect    = "Allow"
    actions   = ["s3vectors:GetIndex"]
    resources = ["${aws_s3vectors_vector_bucket.store.vector_bucket_arn}/index/*"]
  }
}

resource "aws_iam_role_policy" "loader" {
  count = var.loader_role_enabled ? 1 : 0

  name   = "storage-loader"
  role   = aws_iam_role.loader[0].id
  policy = data.aws_iam_policy_document.loader[0].json
}

# ---------------------------------------------------------------------------------------------
# Embedding-ingest role (ingestion window only)
# ---------------------------------------------------------------------------------------------
#
# H13-15: the course embedding-ingest role. The human assumes it (trusted_principal_arns) in an
# approved ingestion window and runs `RagCorpusMain ingest --queue sqs` (SqsBatchProducer enqueues
# the work units, SqsWorkQueue leases, acknowledges, heartbeats and dead-letters them) or the
# manifest queue. It runs outside the VPC, so no SQS interface endpoint exists (H13-15); the
# query worker keeps its DynamoDB job claim and holds no SQS grant.

resource "aws_iam_role" "embedding_ingest" {
  count = var.embedding_ingest_enabled ? 1 : 0

  name                 = "${module.naming.name_prefix}-embedding-ingest"
  description          = "ScholarChain ${var.environment} embedding ingestion (human-run, bounded window)"
  assume_role_policy   = data.aws_iam_policy_document.assume_by_trusted.json
  max_session_duration = 3600
}

data "aws_iam_policy_document" "embedding_ingest" {
  count = var.embedding_ingest_enabled ? 1 : 0

  statement {
    sid       = "ReadGraphRun"
    effect    = "Allow"
    actions   = ["s3:GetObject"]
    resources = ["${local.bucket_arn}/${var.graph_root_prefix}/*"]
  }

  statement {
    sid       = "SemanticContextDocumentsAndManifests"
    effect    = "Allow"
    actions   = ["s3:GetObject", "s3:PutObject"]
    resources = ["${local.bucket_arn}/${var.store_root_prefix}/semantic-context/*"]
  }

  statement {
    sid       = "EmbeddingIngestReports"
    effect    = "Allow"
    actions   = ["s3:GetObject", "s3:PutObject"]
    resources = ["${local.bucket_arn}/${var.store_root_prefix}/reports/embedding-ingest/*"]
  }

  statement {
    sid    = "RunLedgerAndArtifactRegistry"
    effect = "Allow"
    actions = [
      "dynamodb:GetItem",
      "dynamodb:PutItem",
      "dynamodb:UpdateItem",
      "dynamodb:Query",
    ]
    resources = [for t in local.embedding_ingest_tables : aws_dynamodb_table.store[t].arn]
  }

  statement {
    sid       = "IngestProductionIndexes"
    effect    = "Allow"
    actions   = ["s3vectors:GetIndex", "s3vectors:GetVectors", "s3vectors:PutVectors"]
    resources = [for k in sort(keys(aws_s3vectors_index.production)) : aws_s3vectors_index.production[k].index_arn]
  }

  statement {
    sid       = "EmbedWithTitanV2"
    effect    = "Allow"
    actions   = ["bedrock:InvokeModel"]
    resources = [local.embedding_model_arn]
  }

  # H13-15 / SWO-3: the embedding queue and its dead-letter queue (root `workflow`), by ARN built
  # from modules/naming (no state read). SendMessage covers SendMessageBatch (the producer) and the
  # consumer's dead-letter send; DeleteMessage, ChangeMessageVisibility and ReceiveMessage cover
  # their batch forms [U: SQS batch actions authorized by the single-message action, as
  # remembered]. GetQueueAttributes and GetQueueUrl for queue inspection by URL or name. No
  # PurgeQueue, no DeleteQueue or SetQueueAttributes, and no redrive action
  # (StartMessageMoveTask, CancelMessageMoveTask, ListMessageMoveTasks): a DLQ redrive stays a
  # human step under the human's own credentials. The queues use SQS-managed SSE, so no KMS grant.
  statement {
    sid    = "EmbeddingQueueAndDeadLetterQueue"
    effect = "Allow"
    actions = [
      "sqs:ChangeMessageVisibility",
      "sqs:DeleteMessage",
      "sqs:GetQueueAttributes",
      "sqs:GetQueueUrl",
      "sqs:ReceiveMessage",
      "sqs:SendMessage",
    ]
    resources = [local.embedding_queue_arn, local.embedding_dlq_arn]
  }
}

resource "aws_iam_role_policy" "embedding_ingest" {
  count = var.embedding_ingest_enabled ? 1 : 0

  name   = "embedding-ingest"
  role   = aws_iam_role.embedding_ingest[0].id
  policy = data.aws_iam_policy_document.embedding_ingest[0].json
}
