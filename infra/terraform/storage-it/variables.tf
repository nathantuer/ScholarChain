variable "base_state_path" {
  description = "Path of the `base` root's local state, read-only through terraform_remote_state (bucket name)."
  type        = string
  default     = "../base/terraform.tfstate"
}

variable "table_prefix" {
  description = "DynamoDB table name prefix (STORAGE.md section 4: `<prefix>-run-ledger`, ...). Goes into the storage configuration key scholarchain.store.dynamodb.table-prefix."
  type        = string
  default     = "scholarchain-it"

  validation {
    condition     = can(regex("^[a-zA-Z0-9_.-]{3,200}$", var.table_prefix))
    error_message = "table_prefix must be 3-200 characters of letters, digits, '_', '-' or '.'."
  }
}

variable "vector_bucket_name" {
  description = "Name of the S3 Vectors vector bucket (storage configuration key scholarchain.store.vectors.bucket)."
  type        = string
  default     = "scholarchain-it-vectors"

  validation {
    condition     = can(regex("^[a-z0-9][a-z0-9-]{1,61}[a-z0-9]$", var.vector_bucket_name))
    error_message = "vector_bucket_name must be 3-63 lower-case letters, digits or '-', starting and ending with a letter or digit."
  }
}

variable "production_index_dimension" {
  description = <<-EOT
    Vector dimension of the five Phase 8 indexes (STORAGE.md sections 5.2 and 16.6;
    IndexSchemas.all). The dimension is immutable per index. Phase 8 fixed the model: Amazon Titan
    Text Embeddings V2 (amazon.titan-embed-text-v2:0), 1,024 dimensions
    (docs/agent-runs/phase-08/bedrock-titan-verification.md). Leave null (the default) and the
    five indexes and the two Phase 8 roles are NOT created; only the Phase 7 resources are. Set it
    to 1024 only with a reviewed, human-approved plan (README section 11).
  EOT
  type        = number
  default     = null

  validation {
    condition     = var.production_index_dimension == null || (try(var.production_index_dimension >= 1 && var.production_index_dimension <= 4096 && floor(var.production_index_dimension) == var.production_index_dimension, false))
    error_message = "production_index_dimension must be null or a whole number from 1 to 4096 (S3 Vectors limit, STORAGE.md section 5.1)."
  }

  # The *-v1 index names are bound to the Phase 8 model's 1,024 dimensions. Another dimension is
  # another model, which needs new index names (-v2) in IndexSchemas and here, not a new value.
  validation {
    condition     = var.production_index_dimension == null || try(var.production_index_dimension == 1024, false)
    error_message = "production_index_dimension must be null or 1024: the -v1 indexes hold Titan Text Embeddings V2 vectors of 1,024 dimensions; another dimension needs new index names (STORAGE.md section 16.6, Migration)."
  }
}

variable "embedding_ingest_enabled" {
  description = <<-EOT
    Create the Phase 8 embedding-ingest role (iam.tf) for the bounded ingestion window. Default
    false. Requires production_index_dimension. Set to false again after the ingestion to remove
    the role while keeping the indexes, the documents and the retrieval role for Phase 9 (README
    section 11.5).
  EOT
  type        = bool
  default     = false
  nullable    = false

  validation {
    condition     = !var.embedding_ingest_enabled || var.production_index_dimension != null
    error_message = "embedding_ingest_enabled = true needs production_index_dimension (1024): the ingest role is scoped to the five production index ARNs."
  }
}

variable "production_index_distance_metric" {
  description = "Distance metric of the five Phase 8 indexes. IndexSchemas.all uses cosine, so cosine is the only accepted value (review R-P8-2 N-NIT-8); another metric is a new -v2 index in IndexSchemas first, then a reviewed change here."
  type        = string
  default     = "cosine"
  nullable    = false

  validation {
    condition     = var.production_index_distance_metric == "cosine"
    error_message = "production_index_distance_metric must be cosine (IndexSchemas.all; README section 11.1). The metric is immutable: another metric is a new -v2 index, never an edit."
  }
}

variable "store_root_prefix" {
  description = "Key prefix of the storage root {root} in the base bucket (scholarchain.store.root = s3://<bucket>/<prefix>). No leading or trailing slash."
  type        = string
  default     = "scholarchain"

  validation {
    condition     = can(regex("^[a-z0-9][a-z0-9/_-]*[a-z0-9]$", var.store_root_prefix))
    error_message = "store_root_prefix must be a key prefix without a leading or trailing slash."
  }
}

variable "graph_root_prefix" {
  description = "Key prefix of the Phase 6 graph root in the base bucket (scholarchain.store.graph-root = s3a://<bucket>/<prefix>; e301: output/graph). No leading or trailing slash."
  type        = string
  default     = "output/graph"

  validation {
    condition     = can(regex("^[a-z0-9][a-z0-9/_-]*[a-z0-9]$", var.graph_root_prefix))
    error_message = "graph_root_prefix must be a key prefix without a leading or trailing slash."
  }
}

variable "it_object_prefix" {
  description = "Key prefix of the integration-test objects in the base bucket (S3ObjectStoreIT writes it/run-<uuid>/objects/...; the NeptuneIT fixture CSV goes under it too)."
  type        = string
  default     = "it"

  validation {
    condition     = can(regex("^[a-z0-9][a-z0-9/_-]*[a-z0-9]$", var.it_object_prefix))
    error_message = "it_object_prefix must be a key prefix without a leading or trailing slash."
  }
}

variable "trusted_principal_arns" {
  description = <<-EOT
    IAM principals (the human's role or user ARNs) allowed to assume the loader and runtime roles.
    Required, with no default (review R-P7 n5): at least one named role or user ARN. The account
    root is not accepted, and there is no fallback to it. The human names their role before any
    plan.
  EOT
  type        = list(string)
  nullable    = false

  validation {
    condition     = length(var.trusted_principal_arns) > 0
    error_message = "trusted_principal_arns must name at least one IAM role or user ARN (the human's role); the account root is not used as a fallback."
  }

  validation {
    condition     = alltrue([for a in var.trusted_principal_arns : can(regex("^arn:aws:iam::[0-9]{12}:(role|user)/", a))])
    error_message = "trusted_principal_arns entries must be IAM role or user ARNs."
  }
}
