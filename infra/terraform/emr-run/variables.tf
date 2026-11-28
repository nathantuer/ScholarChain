variable "base_state_path" {
  description = "Path of the `base` root's local state file, read (never written) through terraform_remote_state."
  type        = string
  default     = "../base/terraform.tfstate"
}

# --- Stage (I12-2) -------------------------------------------------------------------------------

variable "stage" {
  description = <<-EOT
    Pipeline stage this cluster runs: "graph" (default; Phase 6 GraphRun through spark-submit) or
    "hadoop" (AG-09; the Hadoop MapReduce pipeline through hadoop jar). One stage per cluster:
    entity resolution runs locally between them (README section 14.6).
  EOT
  type        = string
  default     = "graph"
  nullable    = false

  validation {
    condition     = contains(["graph", "hadoop"], var.stage)
    error_message = "stage must be graph or hadoop."
  }
}

# --- Run identity and provenance -----------------------------------------------------------------

variable "graph_run_id" {
  description = "GraphRun --graph-run: the run1:<uuid> ID of this graph run. Required for stage graph; must be null for stage hadoop."
  type        = string
  default     = null

  validation {
    condition     = var.graph_run_id == null || can(regex("^run1:[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$", var.graph_run_id))
    error_message = "graph_run_id must be run1:<lowercase UUID v4>."
  }

  # The run IDs that are set name different runs (review R-I2 F8; GraphRun rejects equal IDs).
  validation {
    condition = (
      length([for v in [var.graph_run_id, var.hadoop_run_id, var.er_run_id] : v if v != null])
      == length(distinct([for v in [var.graph_run_id, var.hadoop_run_id, var.er_run_id] : v if v != null]))
    )
    error_message = "graph_run_id, hadoop_run_id and er_run_id must be different IDs."
  }
}

variable "hadoop_run_id" {
  description = "Stage graph: GraphRun --hadoop-run, the run1:<uuid> ID of the Hadoop run whose curated tree is read. Stage hadoop: HadoopDriver --run-id, the ID of the run this cluster produces. Required for both stages."
  type        = string
  default     = null

  validation {
    condition     = var.hadoop_run_id == null || can(regex("^run1:[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$", var.hadoop_run_id))
    error_message = "hadoop_run_id must be run1:<lowercase UUID v4>."
  }
}

variable "er_run_id" {
  description = "GraphRun --er-run: the run1:<uuid> ID of the entity-resolution run that was uploaded. Required for stage graph; must be null for stage hadoop."
  type        = string
  default     = null

  validation {
    condition     = var.er_run_id == null || can(regex("^run1:[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$", var.er_run_id))
    error_message = "er_run_id must be run1:<lowercase UUID v4>."
  }
}

# --- Stage hadoop inputs (AG-09) -------------------------------------------------------------------

variable "hadoop_inputs" {
  description = <<-EOT
    Stage hadoop: the HadoopDriver --input values, one object per input: `source` (dblp, openalex,
    crossref or orcid), `snapshot` (the snapshot label of the input's .provenance.json sidecar,
    HADOOP.md "Phase 5 evaluation run") and `key` (object key or key prefix of the uploaded file
    or directory under input/, for example input/raw/dblp/<snapshot>/dblp.xml). Each becomes
    --input <source>:<snapshot>:s3a://<bucket>/<key>. Empty for stage graph.
  EOT
  type = list(object({
    source   = string
    snapshot = string
    key      = string
  }))
  default  = []
  nullable = false

  validation {
    condition     = length(var.hadoop_inputs) <= 16
    error_message = "hadoop_inputs holds at most 16 inputs."
  }

  validation {
    condition     = alltrue([for i in var.hadoop_inputs : contains(["dblp", "openalex", "crossref", "orcid"], i.source)])
    error_message = "hadoop_inputs source must be dblp, openalex, crossref or orcid (SourceType manifest keys)."
  }

  # HadoopDriver splits --input at the first two ':' characters, so the snapshot holds none.
  validation {
    condition     = alltrue([for i in var.hadoop_inputs : can(regex("^[A-Za-z0-9._-]{1,128}$", i.snapshot))])
    error_message = "hadoop_inputs snapshot must be 1-128 letters, digits, '.', '_' or '-'."
  }

  # The key becomes part of a URI (HADOOP.md "Paths": no glob characters, no spaces). Under input/
  # only: the instance role reads input/* (base iam.tf).
  validation {
    condition = alltrue([
      for i in var.hadoop_inputs : (
        can(regex("^input/[A-Za-z0-9._/=-]*[A-Za-z0-9._=-]$", i.key))
        && !strcontains(i.key, "..")
        && !strcontains(i.key, "//")
      )
    ])
    error_message = "hadoop_inputs key must start with input/, use only letters, digits and . _ / = -, and contain no '..' or '//'."
  }
}

variable "hadoop_code_version" {
  description = "Stage hadoop: HadoopDriver --code-version, the 40-hex Git commit SHA the Hadoop jar was built from (provenance in the run manifest). Required for stage hadoop; null for stage graph."
  type        = string
  default     = null

  validation {
    condition     = var.hadoop_code_version == null || can(regex("^[0-9a-f]{40}$", var.hadoop_code_version))
    error_message = "hadoop_code_version must be null or a 40-character lowercase hex Git SHA."
  }
}

variable "fetch_timeout_seconds" {
  description = "Stage hadoop: bound of each copy step (jar and configuration from the run bucket to the primary node)."
  type        = number
  default     = 300

  validation {
    condition     = var.fetch_timeout_seconds >= 30 && var.fetch_timeout_seconds <= 600 && floor(var.fetch_timeout_seconds) == var.fetch_timeout_seconds
    error_message = "fetch_timeout_seconds must be a whole number between 30 and 600."
  }
}

# --- Capacity (I12-2, H12-A13) ----------------------------------------------------------------------

variable "core_instance_count" {
  description = "Starting number of m5.xlarge core nodes (Phase 6: 1). With managed scaling it is also the scaling minimum."
  type        = number
  default     = 1

  validation {
    condition     = contains([1, 2], var.core_instance_count)
    error_message = "core_instance_count must be 1 or 2."
  }
}

variable "managed_scaling_enabled" {
  description = <<-EOT
    Attach an EMR managed scaling policy (core group from core_instance_count up to
    managed_scaling_max_units, on-demand only). Default false, so the Phase 6 graph run plan is
    unchanged. Set true for the Phase 15 elasticity runs (scale-out and scale-in observable);
    the cost bound at the maximum is in README section 14.4.
  EOT
  type        = bool
  default     = false
  nullable    = false
}

variable "managed_scaling_max_units" {
  description = "Managed scaling maximum, in core instances (primary not counted [U]). Must be above core_instance_count. Upper bound 3 (README section 14.4 cost bound)."
  type        = number
  default     = 3

  validation {
    condition     = contains([2, 3], var.managed_scaling_max_units)
    error_message = "managed_scaling_max_units must be 2 or 3."
  }
}

variable "started_at" {
  description = "GraphRun --started-at: ISO-8601 UTC instant ending in Z, for example 2026-11-21T18:00:00Z."
  type        = string

  validation {
    condition     = can(regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(\\.[0-9]+)?Z$", var.started_at))
    error_message = "started_at must be an ISO-8601 UTC instant ending in Z."
  }
}

# --- Objects uploaded by scripts/emr-upload-inputs.sh ----------------------------------------------

variable "jar_key" {
  description = "Object key of the stage's assembly jar, under jars/ (stage graph: the GraphRun jar; stage hadoop: the scholarchain-hadoop assembly)."
  type        = string

  validation {
    condition     = can(regex("^jars/[A-Za-z0-9._-]+\\.jar$", var.jar_key))
    error_message = "jar_key must be jars/<name>.jar."
  }
}

variable "jar_sha256" {
  description = "Expected SHA-256 of the jar (printed by scripts/emr-preflight.sh). Recorded as a cluster tag for provenance; stage hadoop also checks it on the primary node before the run."
  type        = string

  validation {
    condition     = can(regex("^[0-9a-f]{64}$", var.jar_sha256))
    error_message = "jar_sha256 must be 64 lowercase hex characters."
  }
}

variable "config_key" {
  description = "Object key of the stage's configuration, under config/ (stage graph: GraphRun HOCON or JSON; stage hadoop: the CONTRACTS.md section 8.1 file with scholarchain.hadoop.output-root = s3a://<bucket>/output/...)."
  type        = string

  validation {
    condition = (
      can(regex("^config/[A-Za-z0-9._/-]*[A-Za-z0-9._-]$", var.config_key))
      && !strcontains(var.config_key, "..")
      && !strcontains(var.config_key, "//")
      && !strcontains("/${var.config_key}/", "/./")
    )
    error_message = "config_key must be config/<name>, without '..', '//', a '.' segment or a trailing '/'."
  }
}

variable "hadoop_input_prefix" {
  description = "Prefix of the uploaded Hadoop curated root (GraphRun --curated-root), without a trailing slash."
  type        = string
  default     = "input/hadoop"

  # Review R-I2 F8: no leading or trailing '/', no '//' and no '..' (GraphRun root validation).
  # Review R-I2R NIT: no '.' segment either ('/./', a leading './', a trailing '/.'); wrapping the
  # value in '/' makes one strcontains test cover all three forms. Same rule on every prefix below.
  # I12-2: output/ is also accepted, so a graph run can read the Hadoop root an EMR hadoop-stage run
  # wrote (for example output/hadoop); the instance role reads output/* (base iam.tf).
  validation {
    condition = (
      can(regex("^(input|output)/[A-Za-z0-9._/-]*[A-Za-z0-9_-]$", var.hadoop_input_prefix))
      && !strcontains(var.hadoop_input_prefix, "..")
      && !strcontains(var.hadoop_input_prefix, "//")
      && !strcontains("/${var.hadoop_input_prefix}/", "/./")
    )
    error_message = "hadoop_input_prefix must start with input/ or output/, must not end with '/', and must not contain '//', '..' or a '.' segment."
  }
}

variable "er_input_prefix" {
  description = "Prefix of the uploaded entity-resolution root (GraphRun --er-root), without a trailing slash."
  type        = string
  default     = "input/er"

  validation {
    condition = (
      can(regex("^input/[A-Za-z0-9._/-]*[A-Za-z0-9_-]$", var.er_input_prefix))
      && !strcontains(var.er_input_prefix, "..")
      && !strcontains(var.er_input_prefix, "//")
      && !strcontains("/${var.er_input_prefix}/", "/./")
    )
    error_message = "er_input_prefix must start with input/, must not end with '/', and must not contain '//', '..' or a '.' segment."
  }
}

variable "graph_output_prefix" {
  description = "Prefix of the graph root (GraphRun --graph-root), without a trailing slash."
  type        = string
  default     = "output/graph"

  validation {
    condition = (
      can(regex("^output/[A-Za-z0-9._/-]*[A-Za-z0-9_-]$", var.graph_output_prefix))
      && !strcontains(var.graph_output_prefix, "..")
      && !strcontains(var.graph_output_prefix, "//")
      && !strcontains("/${var.graph_output_prefix}/", "/./")
    )
    error_message = "graph_output_prefix must start with output/, must not end with '/', and must not contain '//', '..' or a '.' segment."
  }
}

# --- GraphRun master ----------------------------------------------------------------------------

variable "graphrun_master" {
  description = <<-EOT
    GraphRun --master. Leave empty; spark-submit --master yarn supplies it (SPARK.md §1.0).
    Empty (the default) omits the argument. GraphRun accepts an explicit "yarn" (equal to the
    spark-submit master) and fails with exit 2 on any other value, so only "" and "yarn" pass.
  EOT
  type        = string
  default     = ""

  # SPARK.md §1.0 (work order S6 Part C): any value other than the spark-submit master (yarn)
  # makes GraphRun exit 2 before anything is read, so refuse it at plan time.
  validation {
    condition     = contains(["", "yarn"], var.graphrun_master)
    error_message = "graphrun_master must be empty (recommended; SPARK.md §1.0) or \"yarn\"."
  }

  validation {
    condition     = var.graphrun_master == "" || can(regex("^[A-Za-z0-9:/._-]+$", var.graphrun_master))
    error_message = "graphrun_master must be empty or a master URL without spaces or brackets."
  }

  # Review R-I2 F8: a local master would run GraphRun inside the driver JVM on the primary node
  # and ignore the cluster. Case-insensitive.
  validation {
    condition     = var.graphrun_master == "" || !startswith(lower(var.graphrun_master), "local")
    error_message = "graphrun_master must be empty or a non-local master (it must not start with 'local')."
  }
}

# --- Bounds -------------------------------------------------------------------------------------

variable "step_timeout_seconds" {
  description = "Wall-clock bound of the spark-submit step (`timeout` wrapper). Decision register: 45 minutes."
  type        = number
  default     = 2700

  validation {
    condition     = var.step_timeout_seconds >= 60 && var.step_timeout_seconds <= 2700
    error_message = "step_timeout_seconds must be between 60 and 2700 (the approved 45-minute cap)."
  }
}

variable "step_kill_after_seconds" {
  description = "timeout --kill-after: seconds between SIGTERM and SIGKILL when spark-submit outlives step_timeout_seconds. Worst-case step time is step_timeout_seconds + this (2700 + 120 = 2,820 s)."
  type        = number
  default     = 120

  validation {
    condition     = var.step_kill_after_seconds >= 1 && var.step_kill_after_seconds <= 120 && floor(var.step_kill_after_seconds) == var.step_kill_after_seconds
    error_message = "step_kill_after_seconds must be a whole number between 1 and 120."
  }
}

variable "idle_timeout_seconds" {
  description = "EMR auto-termination idle timeout. Decision register: 15 minutes."
  type        = number
  default     = 900

  validation {
    condition     = var.idle_timeout_seconds >= 60 && var.idle_timeout_seconds <= 900
    error_message = "idle_timeout_seconds must be between 60 and 900 (the approved 15-minute cap)."
  }
}
