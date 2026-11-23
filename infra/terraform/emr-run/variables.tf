variable "base_state_path" {
  description = "Path of the `base` root's local state file, read (never written) through terraform_remote_state."
  type        = string
  default     = "../base/terraform.tfstate"
}

# --- Run identity and provenance -----------------------------------------------------------------

variable "graph_run_id" {
  description = "GraphRun --graph-run: the run1:<uuid> ID of this graph run."
  type        = string

  validation {
    condition     = can(regex("^run1:[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$", var.graph_run_id))
    error_message = "graph_run_id must be run1:<lowercase UUID v4>."
  }

  # The three run IDs name three different runs (review R-I2 F8; GraphRun rejects equal IDs).
  validation {
    condition     = var.graph_run_id != var.hadoop_run_id && var.graph_run_id != var.er_run_id && var.hadoop_run_id != var.er_run_id
    error_message = "graph_run_id, hadoop_run_id and er_run_id must be three different IDs."
  }
}

variable "hadoop_run_id" {
  description = "GraphRun --hadoop-run: the run1:<uuid> ID of the Hadoop run whose curated tree was uploaded."
  type        = string

  validation {
    condition     = can(regex("^run1:[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$", var.hadoop_run_id))
    error_message = "hadoop_run_id must be run1:<lowercase UUID v4>."
  }
}

variable "er_run_id" {
  description = "GraphRun --er-run: the run1:<uuid> ID of the entity-resolution run that was uploaded."
  type        = string

  validation {
    condition     = can(regex("^run1:[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$", var.er_run_id))
    error_message = "er_run_id must be run1:<lowercase UUID v4>."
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
  description = "Object key of the GraphRun assembly jar, under jars/."
  type        = string

  validation {
    condition     = can(regex("^jars/[A-Za-z0-9._-]+\\.jar$", var.jar_key))
    error_message = "jar_key must be jars/<name>.jar."
  }
}

variable "jar_sha256" {
  description = "Expected SHA-256 of the jar (printed by scripts/emr-preflight.sh). Recorded as a cluster tag for provenance."
  type        = string

  validation {
    condition     = can(regex("^[0-9a-f]{64}$", var.jar_sha256))
    error_message = "jar_sha256 must be 64 lowercase hex characters."
  }
}

variable "config_key" {
  description = "Object key of the GraphRun configuration (HOCON or JSON), under config/."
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
  validation {
    condition = (
      can(regex("^input/[A-Za-z0-9._/-]*[A-Za-z0-9_-]$", var.hadoop_input_prefix))
      && !strcontains(var.hadoop_input_prefix, "..")
      && !strcontains(var.hadoop_input_prefix, "//")
      && !strcontains("/${var.hadoop_input_prefix}/", "/./")
    )
    error_message = "hadoop_input_prefix must start with input/, must not end with '/', and must not contain '//', '..' or a '.' segment."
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
