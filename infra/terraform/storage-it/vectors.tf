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
  # IndexSchemas.CommonNonFilterable (sorted, as IndexSpec stores it).
  common_non_filterable = [
    "embeddingModel",
    "evidenceCount",
    "evidenceRef",
    "templateVersion",
    "textHash",
    "textS3Uri",
  ]

  # The five Phase 8 indexes (IndexSchemas.all). paper-abstract-v1 adds venueEdgeId (7 keys; the
  # limit is 10 per index [V9]).
  production_indexes = {
    "researcher-profile-v1"        = local.common_non_filterable
    "collaboration-community-v1"   = local.common_non_filterable
    "paper-abstract-v1"            = sort(concat(local.common_non_filterable, ["venueEdgeId"]))
    "collaboration-path-v1"        = local.common_non_filterable
    "topic-institution-summary-v1" = local.common_non_filterable
  }

  # Created only when Phase 8 has fixed the dimension (variables.tf).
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
    Name = each.key
  }
}
