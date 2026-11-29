variable "environment" {
  description = "Environment name (default course); goes into names and the `environment` tag."
  type        = string
  default     = "course"

  validation {
    condition     = can(regex("^[a-z][a-z0-9]{1,15}$", var.environment))
    error_message = "environment must be 2-16 lower-case letters or digits, starting with a letter."
  }
}

variable "cost_guard" {
  description = "Value of the `cost-guard` tag (course: destroy-after-course)."
  type        = string
  default     = "destroy-after-course"

  validation {
    condition     = contains(["destroy-after-course", "destroy-after-test", "persistent"], var.cost_guard)
    error_message = "cost_guard must be destroy-after-course, destroy-after-test or persistent."
  }
}

variable "base_state_path" {
  description = "Path of the live `base` root's local state, read-only (run bucket name, EMR role ARNs)."
  type        = string
  default     = "../base/terraform.tfstate"
}

variable "trusted_principal_arns" {
  description = <<-EOT
    IAM principals (the human's role or user ARNs) allowed to assume the deployment-execution
    role. Required, no default, no account-root fallback (as storage-it, review R-P7 n5).
  EOT
  type        = list(string)
  nullable    = false

  validation {
    condition     = length(var.trusted_principal_arns) > 0
    error_message = "trusted_principal_arns must name at least one IAM role or user ARN; the account root is not used as a fallback."
  }

  validation {
    condition     = alltrue([for a in var.trusted_principal_arns : can(regex("^arn:aws:iam::[0-9]{12}:(role|user)/", a))])
    error_message = "trusted_principal_arns entries must be IAM role or user ARNs."
  }
}

# --- Data store names the runtime reads and writes ---------------------------------------------
#
# Default (null): the names the `data` root creates, taken from `modules/naming`
# (`module.naming.table_prefix`, tables `scholarchain-<env>-<suffix>`; `module.naming.vector_bucket_name`,
# `scholarchain-<env>-vectors`), so the course environment needs no override. An explicit value
# overrides the default, for example `scholarchain-it` and `scholarchain-it-vectors` to scope the
# policies to the disposable `storage-it` stores (README section 13.9). The policy ARNs are computed
# from the names, so this root plans before the data roots exist.

variable "table_prefix" {
  description = "DynamoDB table name prefix (tables `<prefix>-query-session`, `-evidence-bundle`, ...; STORAGE.md section 4). Null (default) means module.naming.table_prefix (the `data` root's tables); an explicit value overrides it (for example scholarchain-it to scope to storage-it)."
  type        = string
  default     = null

  validation {
    condition     = var.table_prefix == null || can(regex("^scholarchain-[a-z0-9.-]{1,40}$", var.table_prefix))
    error_message = "table_prefix must be null or start with scholarchain- (the DynamoDB gateway endpoint policy of `network` admits only scholarchain-* tables)."
  }
}

variable "vector_bucket_name" {
  description = "S3 Vectors vector bucket that holds the five production indexes. Null (default) means module.naming.vector_bucket_name (the `data` root's bucket); an explicit value overrides it (for example scholarchain-it-vectors to scope to storage-it)."
  type        = string
  default     = null

  validation {
    condition     = var.vector_bucket_name == null || can(regex("^[a-z0-9][a-z0-9-]{1,61}[a-z0-9]$", var.vector_bucket_name))
    error_message = "vector_bucket_name must be null or 3-63 lower-case letters, digits or '-'."
  }
}

variable "production_index_names" {
  description = "The five production S3 Vectors indexes (IndexSchemas.all; storage-it vectors.tf). The runtime queries only these."
  type        = list(string)
  default = [
    "researcher-profile-v1",
    "collaboration-community-v1",
    "paper-abstract-v1",
    "collaboration-path-v1",
    "topic-institution-summary-v1",
  ]

  validation {
    condition     = length(var.production_index_names) == 5 && length(distinct(var.production_index_names)) == 5
    error_message = "production_index_names must list five distinct index names (H12-A10)."
  }
}

variable "store_root_prefix" {
  description = "Key prefix of the storage root in the base bucket (storage-it store_root_prefix)."
  type        = string
  default     = "scholarchain"

  validation {
    condition     = can(regex("^[a-z0-9][a-z0-9/_-]*[a-z0-9]$", var.store_root_prefix))
    error_message = "store_root_prefix must be a key prefix without a leading or trailing slash."
  }
}

variable "graph_root_prefix" {
  description = "Key prefix of the graph root in the base bucket (Phase 6 GraphRun output; the runtime reads its Parquet tables)."
  type        = string
  default     = "output/graph"

  validation {
    condition     = can(regex("^[a-z0-9][a-z0-9/_-]*[a-z0-9]$", var.graph_root_prefix))
    error_message = "graph_root_prefix must be a key prefix without a leading or trailing slash."
  }
}

variable "neptune_cluster_resource_id" {
  description = <<-EOT
    Resource ID (cluster-XXXX) of the production Neptune cluster (I12-2), from that root's
    output after the human applied it. Null (default): no Neptune grant is created, because the
    neptune-db resource ARN needs the cluster resource ID and no value may be invented.
  EOT
  type        = string
  default     = null

  validation {
    condition     = var.neptune_cluster_resource_id == null || can(regex("^cluster-[A-Z0-9]{10,40}$", var.neptune_cluster_resource_id))
    error_message = "neptune_cluster_resource_id must be null or a Neptune cluster resource ID (cluster-...)."
  }
}

# --- Model provider (gated) ---------------------------------------------------------------------

variable "model_invoke_enabled" {
  description = <<-EOT
    Grant bedrock:InvokeModel to the query-api and query-worker task roles, on exactly
    `generation_model_arns` (answer synthesis, rag mode = live). Default false: no task role can
    call a generation model. The deployed configuration runs the offline synthesizer; live
    synthesis needs a configuration change, a human budget approval and H13-2 approval. Since
    Phase 13 (M5) this flag no longer grants the query-embedding model; see
    query_embedding_enabled.
  EOT
  type        = bool
  default     = false
  nullable    = false
}

variable "query_embedding_enabled" {
  description = <<-EOT
    Grant bedrock:InvokeModel to the query-api and query-worker task roles on the Titan Text
    Embeddings V2 foundation model only (embedding_model_id), for the rag semantic-context stage
    (scholarchain.rag.runtime.semantic.enabled = true) that embeds each query. Default false: the
    deployed configuration has semantic.enabled = false and makes no Titan call. Separate from
    model_invoke_enabled (M5), so semantic retrieval never implies generation access. Each query
    embedding is a paid call; enabling it needs a human budget approval (H13-2, H13-11).
  EOT
  type        = bool
  default     = false
  nullable    = false
}

variable "generation_model_arns" {
  description = <<-EOT
    ARNs of the approved generation model (H9-1: Claude Haiku 4.5 through Bedrock Converse). The
    exact model ID, and whether us-east-2 needs a cross-Region inference profile, are [U]: when an
    inference profile is used, list the inference-profile ARN AND the foundation-model ARN in every
    Region the profile routes to. Empty by default. Required (non-empty) when model_invoke_enabled.
  EOT
  type        = list(string)
  default     = []
  nullable    = false

  validation {
    condition     = alltrue([for a in var.generation_model_arns : can(regex("^arn:aws:bedrock:[a-z0-9-]+:([0-9]{12})?:(foundation-model|inference-profile)/[A-Za-z0-9.:_-]+$", a))])
    error_message = "generation_model_arns entries must be Bedrock foundation-model or inference-profile ARNs (no wildcard)."
  }
}

variable "embedding_model_id" {
  description = "Query embedding model (Phase 8: Titan Text Embeddings V2, 1,024 dimensions; storage-it embedding.tf)."
  type        = string
  default     = "amazon.titan-embed-text-v2:0"

  validation {
    condition     = can(regex("^[a-z0-9.-]+:[0-9]+$", var.embedding_model_id))
    error_message = "embedding_model_id must be a Bedrock model ID such as amazon.titan-embed-text-v2:0."
  }
}

# --- Secret and sessions ------------------------------------------------------------------------

variable "secret_recovery_window_days" {
  description = "Days Secrets Manager keeps the API-key-hash secret after a deletion request (7-30; 0 = immediate deletion is not offered here)."
  type        = number
  default     = 7

  validation {
    condition     = var.secret_recovery_window_days >= 7 && var.secret_recovery_window_days <= 30
    error_message = "secret_recovery_window_days must be between 7 and 30."
  }
}

variable "deployment_role_max_session_seconds" {
  description = "Maximum session length of the deployment-execution role."
  type        = number
  default     = 3600

  validation {
    condition     = var.deployment_role_max_session_seconds >= 900 && var.deployment_role_max_session_seconds <= 3600
    error_message = "deployment_role_max_session_seconds must be between 900 and 3600."
  }
}
