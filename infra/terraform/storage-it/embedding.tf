# Phase 8 roles (work order I8-1; STORAGE.md sections 16.5 and 16.7; RAG.md section 9):
#
# - embedding ingest: assumed by the human for the bounded ingestion (rag's RagCorpusMain
#   build-corpus and ingest, which call storage's EmbeddingCommands.plan and .ingest). Reads the
#   Phase 6 graph outputs, writes the semantic-context documents and the embedding manifest
#   (put-if-absent), writes the attempt reports, reads and writes the RunLedger and
#   ArtifactRegistry items (ledger, ingest-run registration, index occupant and index binding),
#   embeds with Titan Text Embeddings V2, and reads and writes vectors in the five indexes.
#   Created only while embedding_ingest_enabled = true (the ingestion window).
# - semantic retrieval (Phase 9 runtime, read-only): embeds the query text with the same model,
#   queries the five indexes, reads the documents it returns, and reads the index bindings for the
#   start check of SemanticRetrieval.checkBindings (section 16.7).
#
# Both exist only when the five production indexes exist (production_index_dimension set), so the
# Phase 7 default plan is unchanged. No action is `*` and no resource is `*`. Neither role gets a
# create, delete or administrative action on a vector bucket, an index, a table, a bucket or an
# object: no CreateVectorBucket, CreateIndex, DeleteIndex, DeleteVectorBucket, DeleteVectors,
# DeleteObject or DeleteItem. Neither role has s3:ListBucket (see README section 11.2 on 403 versus
# 404 for an absent object). Trust: the same named principals as the Phase 7 roles
# (trusted_principal_arns, no account-root fallback); the ECS task trust of the retrieval role is
# a Phase 12/13 addition.

locals {
  phase8_enabled = var.production_index_dimension != null
  ingest_enabled = local.phase8_enabled && var.embedding_ingest_enabled

  # Titan Text Embeddings V2, In-Region in us-east-2, on-demand (bedrock-titan-verification.md
  # [VB]). A foundation-model ARN has no account ID. No inference profile is used (Geo and Global
  # cross-Region inference are not supported for this model in us-east-2 [VB]).
  embedding_model_id  = "amazon.titan-embed-text-v2:0"
  embedding_model_arn = "arn:${local.partition}:bedrock:${local.region}::foundation-model/${local.embedding_model_id}"

  # The five production index ARNs (empty while the indexes do not exist).
  production_index_arns = [for k in sort(keys(aws_s3vectors_index.production)) : aws_s3vectors_index.production[k].index_arn]

  # Tables the ingest path uses (STORAGE.md sections 4.1, 4.5, 16.5): RunLedger (attempt header,
  # BATCH steps, earlier attempts for resume) and ArtifactRegistry (ingest-run registration,
  # index occupant, index binding). EmbeddingCommands builds its stores from exactly these two.
  embedding_ingest_tables = ["artifact-registry", "run-ledger"]
}

# ---------------------------------------------------------------------------------------------
# Embedding-ingest role (Phase 8 ingestion window only)
# ---------------------------------------------------------------------------------------------

resource "aws_iam_role" "embedding_ingest" {
  count = local.ingest_enabled ? 1 : 0

  name                 = "scholarchain-it-embedding-ingest"
  description          = "ScholarChain Phase 8 embedding ingestion (human-run, bounded window); storage-it stack"
  assume_role_policy   = data.aws_iam_policy_document.assume_by_trusted.json
  max_session_duration = 3600

  tags = {
    phase = "phase-08"
  }
}

data "aws_iam_policy_document" "embedding_ingest" {
  count = local.ingest_enabled ? 1 : 0

  # --- S3 (STORAGE.md sections 2.2, 2.4, 16.3) ---

  # The corpus builder reads the Phase 6 graph outputs (load manifests, Parquet tables,
  # _RUN_COMPLETE.json) under the graph root. HeadObject is authorized by s3:GetObject.
  statement {
    sid       = "ReadGraphRun"
    effect    = "Allow"
    actions   = ["s3:GetObject"]
    resources = ["${local.bucket_arn}/${var.graph_root_prefix}/*"]
  }

  # putIfAbsent (PutObject with If-None-Match: *, then HeadObject on 412) of the summary and chunk
  # documents and of the embedding manifest (header, parts, plan-rejected.jsonl); GetObject reads
  # the manifest back (hash check before any write) and the newest earlier manifest of an index
  # binding (SLOT_KEY_CHANGED check). No DeleteObject: keys are never overwritten.
  statement {
    sid       = "SemanticContextDocumentsAndManifests"
    effect    = "Allow"
    actions   = ["s3:GetObject", "s3:PutObject"]
    resources = ["${local.bucket_arn}/${var.store_root_prefix}/semantic-context/*"]
  }

  # Attempt reports: {root}/reports/embedding-ingest/graph-run=.../ingest=.../attempt=.../
  # (load-report.json, unit-outcomes.jsonl, rejected-records.jsonl, run-manifest.json). Only the
  # embedding-ingest subtree, not the whole reports zone.
  statement {
    sid       = "EmbeddingIngestReports"
    effect    = "Allow"
    actions   = ["s3:GetObject", "s3:PutObject"]
    resources = ["${local.bucket_arn}/${var.store_root_prefix}/reports/embedding-ingest/*"]
  }

  # --- DynamoDB (sections 4.1, 4.5, 16.5): putIdempotent and create-only puts (PutItem with a
  # condition, GetItem fallback), conditional UpdateItem (ledger transitions, occupant, binding
  # append), paged Query (earlier attempts, steps). IAM has no condition key that requires a
  # ConditionExpression, so "conditional" is enforced by the repositories, not here. No Scan, no
  # BatchWriteItem (section 4.6), no DeleteItem. ---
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

  # --- S3 Vectors (sections 5.5, 5.6, 16.5) on the five explicit index ARNs only ---
  #
  # GetIndex: the runner's describeIndex of each index against its IndexSpec. That GetIndex is the
  # action behind describeIndex is [U] (STORAGE.md section 14 item 26). Scoped to the five ARNs
  # (not <bucket>/index/*, unlike the Phase 7 loader): the indexes always exist while this role
  # does, so an absent index answers access denied, which also stops the attempt (FAIL_FAST).
  # GetVectors: the skip-unchanged, KEY_TEXT_CONFLICT and STALE_MODEL check and --verify.
  # PutVectors: the batches.
  statement {
    sid       = "IngestProductionIndexes"
    effect    = "Allow"
    actions   = ["s3vectors:GetIndex", "s3vectors:GetVectors", "s3vectors:PutVectors"]
    resources = local.production_index_arns
  }

  # --- Bedrock: DOCUMENT embeddings, one inputText per InvokeModel [VB]. The one model only. ---
  statement {
    sid       = "EmbedWithTitanV2"
    effect    = "Allow"
    actions   = ["bedrock:InvokeModel"]
    resources = [local.embedding_model_arn]
  }
}

resource "aws_iam_role_policy" "embedding_ingest" {
  count = local.ingest_enabled ? 1 : 0

  name   = "embedding-ingest"
  role   = aws_iam_role.embedding_ingest[0].id
  policy = data.aws_iam_policy_document.embedding_ingest[0].json
}

# ---------------------------------------------------------------------------------------------
# Semantic-retrieval role (Phase 9 runtime, read-only)
# ---------------------------------------------------------------------------------------------

resource "aws_iam_role" "semantic_retrieval" {
  count = local.phase8_enabled ? 1 : 0

  name                 = "scholarchain-it-semantic-retrieval-ro"
  description          = "ScholarChain semantic retrieval (Phase 9 runtime), read-only; storage-it stack"
  assume_role_policy   = data.aws_iam_policy_document.assume_by_trusted.json
  max_session_duration = 3600

  tags = {
    phase = "phase-08"
  }
}

data "aws_iam_policy_document" "semantic_retrieval" {
  count = local.phase8_enabled ? 1 : 0

  # SemanticRetrieval.search: QueryVectors; a query with a filter or returnMetadata also needs
  # GetVectors [V9] (section 5.6). Every query filters on embeddingModel and runId (section 16.7).
  statement {
    sid       = "QueryProductionIndexes"
    effect    = "Allow"
    actions   = ["s3vectors:QueryVectors", "s3vectors:GetVectors"]
    resources = local.production_index_arns
  }

  # SemanticRetrieval.fetchText: HeadObject (authorized by GetObject) and GetObject of the summary
  # and chunk documents a hit points to (textS3Uri, evidenceRef).
  statement {
    sid       = "ReadSemanticContextDocuments"
    effect    = "Allow"
    actions   = ["s3:GetObject"]
    resources = ["${local.bucket_arn}/${var.store_root_prefix}/semantic-context/*"]
  }

  # QUERY embeddings with the same model as the stored vectors (section 16.7, MODEL_MISMATCH).
  statement {
    sid       = "EmbedQueriesWithTitanV2"
    effect    = "Allow"
    actions   = ["bedrock:InvokeModel"]
    resources = [local.embedding_model_arn]
  }

  # SemanticRetrieval.checkBindings (section 16.7): reads the index-binding items
  # (pk S3_VECTORS#<bucket>, sk INDEX#<index>) of the ArtifactRegistry table, read-only. Not in the
  # work order's action list; added because section 16.7 makes the check part of retrieval start.
  statement {
    sid       = "ReadIndexBindings"
    effect    = "Allow"
    actions   = ["dynamodb:GetItem"]
    resources = [aws_dynamodb_table.store["artifact-registry"].arn]
  }
}

resource "aws_iam_role_policy" "semantic_retrieval" {
  count = local.phase8_enabled ? 1 : 0

  name   = "semantic-retrieval-read-only"
  role   = aws_iam_role.semantic_retrieval[0].id
  policy = data.aws_iam_policy_document.semantic_retrieval[0].json
}
