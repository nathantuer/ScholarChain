# S3 Vectors (STORAGE.md section 5.2, ruling O9: Terraform creates the vector bucket and the
# indexes; no test, loader or CLI subcommand creates or deletes one). Each index's immutable
# settings (name, dimension, distance metric, data type float32, non-filterable keys) are copied
# from its IndexSpec (modules/storage/.../vectors/IndexSchemas.scala and S3VectorsIT.TestIndex),
# the single source; VectorLoader refuses an index whose describeIndex differs
# (INDEX_SPEC_MISMATCH). A change to any immutable setting is a new index name (-v2), never an
# in-place change.
#
# A bucket created on or after 2026-09-30 is ENHANCED by default (section 5.1 [V9]); the design
# fits every CLASSIC limit, so no index-mode setting is made here.

locals {
  # IndexSchemas.CommonNonFilterable after the Phase 8 change (STORAGE.md section 16.6), sorted as
  # IndexSpec stores it: 7 keys. Phase 7 had 6 keys including embeddingModel; embeddingModel is
  # filterable since Phase 8 (every query filters on it, section 16.7), and chunkCount and
  # ingestRunId are new non-filterable keys. The indexes were never created, so this is not a
  # migration.
  common_non_filterable = [
    "chunkCount",
    "evidenceCount",
    "evidenceRef",
    "ingestRunId",
    "templateVersion",
    "textHash",
    "textS3Uri",
  ]

  # The five Phase 8 indexes (IndexSchemas.all). paper-abstract-v1 adds venueEdgeId (8 keys; the
  # limit is 10 per index [V9]); the other four have the 7 common keys.
  #
  # IMMUTABLE: name, dimension, distance metric, data type and the non-filterable key set cannot
  # change on an existing index. Any change to one of them is a NEW index name (for example
  # researcher-profile-v2: a new IndexSchemas entry first, then a new key here), never an edit of
  # an existing entry (STORAGE.md section 16.6, "Migration"). Terraform would plan an edit here as
  # destroy and re-create, which deletes every vector of that index: a plan that shows a replace of
  # aws_s3vectors_index.production is a stop condition (README section 11).
  production_indexes = {
    "researcher-profile-v1"        = local.common_non_filterable
    "collaboration-community-v1"   = local.common_non_filterable
    "paper-abstract-v1"            = sort(concat(local.common_non_filterable, ["venueEdgeId"]))
    "collaboration-path-v1"        = local.common_non_filterable
    "topic-institution-summary-v1" = local.common_non_filterable
  }

  # Created only when the dimension is set (variables.tf; 1024 for the Phase 8 run, Titan Text
  # Embeddings V2, bedrock-titan-verification.md).
  production_indexes_enabled = var.production_index_dimension == null ? {} : local.production_indexes

  # S3VectorsIT.TestIndex (STORAGE.md section 9; S7-4 report).
  test_index = {
    name                = "scholarchain-it-test-v1"
    dimension           = 8
    distance_metric     = "cosine"
    non_filterable_keys = ["textHash", "textS3Uri"]
  }
}

resource "aws_s3vectors_vector_bucket" "store" {
  vector_bucket_name = var.vector_bucket_name

  # SSE-S3 (no KMS key, no KMS charge), the same choice as the base bucket.
  encryption_configuration {
    sse_type = "AES256"
  }

  tags = {
    Name = var.vector_bucket_name
  }
}

resource "aws_s3vectors_index" "it_test" {
  vector_bucket_name = aws_s3vectors_vector_bucket.store.vector_bucket_name
  index_name         = local.test_index.name
  data_type          = "float32"
  dimension          = local.test_index.dimension
  distance_metric    = local.test_index.distance_metric

  metadata_configuration {
    non_filterable_metadata_keys = local.test_index.non_filterable_keys
  }

  tags = {
    Name = local.test_index.name
  }
}

# Every attribute below is immutable (see the comment on local.production_indexes): a change is a
# new index name, never an in-place edit.
resource "aws_s3vectors_index" "production" {
  for_each = local.production_indexes_enabled

  vector_bucket_name = aws_s3vectors_vector_bucket.store.vector_bucket_name
  index_name         = each.key
  data_type          = "float32"
  dimension          = var.production_index_dimension
  distance_metric    = var.production_index_distance_metric

  metadata_configuration {
    non_filterable_metadata_keys = each.value
  }

  tags = {
    Name  = each.key
    phase = "phase-08"
  }
}
