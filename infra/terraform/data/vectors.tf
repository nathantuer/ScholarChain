# S3 Vectors of the course environment (H12-A10; STORAGE.md sections 5.2, 16.6; RAG.md).
#
# One vector bucket with the five production indexes of IndexSchemas.all: dimension 1024 (Titan
# Text Embeddings V2 default output, the approved Phase 8 model), cosine, float32, and the
# non-filterable keys copied from IndexSchemas (module `naming`, the same lists as
# storage-it/vectors.tf). The integration-test index (`scholarchain-it-test-v1`, dimension 8)
# stays in `storage-it`, so tests never write into these indexes.
#
# IMMUTABLE: name, dimension, metric, data type and non-filterable keys. A change is a new -v2 index
# name, never an edit; a plan that shows a replace of aws_s3vectors_index.production is a stop
# condition (it deletes the index's vectors).
#
# Access: IAM only (no vector bucket policy). Readers are the query-api and query-worker task
# roles (identity, QueryVectors and GetVectors on the five index ARNs) and the ingest role below.
# No role anywhere has a create, delete or administrative S3 Vectors action.

resource "aws_s3vectors_vector_bucket" "store" {
  vector_bucket_name = local.vector_bucket_name

  # SSE-S3, the same choice as the base bucket and storage-it (no KMS key, no KMS charge).
  encryption_configuration {
    sse_type = "AES256"
  }

  tags = {
    Name = local.vector_bucket_name
  }
}

resource "aws_s3vectors_index" "production" {
  for_each = module.naming.production_indexes

  vector_bucket_name = aws_s3vectors_vector_bucket.store.vector_bucket_name
  index_name         = each.key
  data_type          = "float32"
  dimension          = module.naming.production_index_dimension
  distance_metric    = "cosine"

  metadata_configuration {
    non_filterable_metadata_keys = each.value
  }

  tags = {
    Name = each.key
  }
}
