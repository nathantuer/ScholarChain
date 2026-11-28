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
  description = "Value of the `cost-guard` tag (course: destroy-after-course; persistent environments: persistent)."
  type        = string
  default     = "destroy-after-course"

  validation {
    condition     = contains(["destroy-after-course", "destroy-after-test", "persistent"], var.cost_guard)
    error_message = "cost_guard must be destroy-after-course, destroy-after-test or persistent."
  }
}

variable "base_state_path" {
  description = "Path of the live `base` root's local state, read-only (run bucket name)."
  type        = string
  default     = "../base/terraform.tfstate"
}

variable "stateful_protection_enabled" {
  description = <<-EOT
    Point-in-time recovery and deletion protection on the six tables (H12-A8). Default false for the
    disposable course environment: PITR bills per GB-month of table data [U], every table is
    rebuilt from S3 (graph outputs, semantic-context documents and evidence written put-if-absent)
    or holds per-request runtime records, and deletion protection would block the human's
    end-of-course destroy. Must be true when cost_guard = "persistent" (checked).
  EOT
  type        = bool
  default     = false
  nullable    = false
}

variable "store_root_prefix" {
  description = "Key prefix of the storage root in the base bucket (scholarchain.store.root = s3://<bucket>/<prefix>)."
  type        = string
  default     = "scholarchain"

  validation {
    condition     = can(regex("^[a-z0-9][a-z0-9/_-]*[a-z0-9]$", var.store_root_prefix))
    error_message = "store_root_prefix must be a key prefix without a leading or trailing slash."
  }
}

variable "graph_root_prefix" {
  description = "Key prefix of the graph root in the base bucket (GraphRun --graph-root; e301: output/graph)."
  type        = string
  default     = "output/graph"

  validation {
    condition     = can(regex("^[a-z0-9][a-z0-9/_-]*[a-z0-9]$", var.graph_root_prefix))
    error_message = "graph_root_prefix must be a key prefix without a leading or trailing slash."
  }
}

# --- Human-assumed roles (off by default) ------------------------------------------------------

variable "loader_role_enabled" {
  description = "Create the storage loader role for these stores (human-run StorageLoadMain). Default false."
  type        = bool
  default     = false
  nullable    = false
}

variable "embedding_ingest_enabled" {
  description = "Create the embedding-ingest role for these stores (human-run RagCorpusMain build-corpus and ingest, README section 11.4), for the ingestion window only. Default false."
  type        = bool
  default     = false
  nullable    = false
}

variable "trusted_principal_arns" {
  description = <<-EOT
    IAM principals (the human's role or user ARNs) allowed to assume the loader and ingest roles.
    Required (non-empty) when either role is enabled; no account-root fallback (review R-P7 n5).
  EOT
  type        = list(string)
  default     = []
  nullable    = false

  validation {
    condition     = alltrue([for a in var.trusted_principal_arns : can(regex("^arn:aws:iam::[0-9]{12}:(role|user)/", a))])
    error_message = "trusted_principal_arns entries must be IAM role or user ARNs."
  }
}

variable "embedding_model_id" {
  description = "Embedding model of the five indexes (Phase 8: Titan Text Embeddings V2, 1,024 dimensions)."
  type        = string
  default     = "amazon.titan-embed-text-v2:0"

  validation {
    condition     = var.embedding_model_id == "amazon.titan-embed-text-v2:0"
    error_message = "The -v1 indexes hold Titan Text Embeddings V2 vectors; another model needs new -v2 index names (STORAGE.md section 16.6)."
  }
}
