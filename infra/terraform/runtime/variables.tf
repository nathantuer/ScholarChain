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

variable "network_state_path" {
  description = "Path of the `network` root's local state, read-only (subnets, security groups, Cloud Map services, endpoint flag)."
  type        = string
  default     = "../network/terraform.tfstate"
}

variable "identity_state_path" {
  description = "Path of the `identity` root's local state, read-only (execution and task roles, secret ARN, data-store names)."
  type        = string
  default     = "../identity/terraform.tfstate"
}

variable "base_state_path" {
  description = "Path of the live `base` root's local state, read-only (run bucket name for SCHOLARCHAIN_STORE_ROOT and SCHOLARCHAIN_STORE_GRAPH_ROOT)."
  type        = string
  default     = "../base/terraform.tfstate"
}

variable "neptune_state_path" {
  description = "Path of the `neptune` root's local state, read-only (neptune_enabled, cluster endpoint, port for the SCHOLARCHAIN_STORE_NEPTUNE_* variables)."
  type        = string
  default     = "../neptune/terraform.tfstate"
}

variable "image_tag" {
  description = <<-EOT
    Image tag of every task definition: the full 40-hex Git commit SHA the services image was
    built from (H12-A12: immutable Git SHA tags). Required, no default. Registering a task
    definition does not check that the tag exists; a task started with a missing tag fails to pull.
  EOT
  type        = string

  validation {
    condition     = can(regex("^[0-9a-f]{40}$", var.image_tag))
    error_message = "image_tag must be a 40-character lowercase hex Git SHA."
  }
}

variable "desired_counts" {
  description = <<-EOT
    Desired task count per service role. Default 0 for every role (H12-A12): nothing runs and
    nothing bills. Each value 0..2 (P8: capacity above that needs human thresholds). A value above
    0 needs services_backend_ready = true and the network interface endpoints (precondition).
  EOT
  type        = map(number)
  default = {
    "query-api"    = 0
    "query-worker" = 0
    "jobs-api"     = 0
    "evidence-api" = 0
    "graph-api"    = 0
    "explain-api"  = 0
  }
  nullable = false

  validation {
    condition     = length(var.desired_counts) == 6 && alltrue([for k in ["query-api", "query-worker", "jobs-api", "evidence-api", "graph-api", "explain-api"] : contains(keys(var.desired_counts), k)])
    error_message = "desired_counts must name exactly the six service roles."
  }

  validation {
    condition     = alltrue([for v in values(var.desired_counts) : v >= 0 && v <= 2 && floor(v) == v])
    error_message = "Each desired count must be a whole number from 0 to 2."
  }
}

variable "services_backend_ready" {
  description = <<-EOT
    Operator confirmation, for the image named by image_tag, that it was built from a commit with
    the services' `aws` backend (SWO-1, Phase 13 Sv13-1: Backing.aws, credentials = container)
    and contains the deployed configuration at services_config_path (application.aws.conf staged
    by build-engineer, B13-2) with backend = "aws" and auth.keys-env = "SCHOLARCHAIN_API_KEY_HASHES",
    and that the graph run, load and ACTIVE activation the backend opens at startup exist in this
    environment (otherwise query-api and query-worker stay not-ready). Default false. Any desired
    count above 0 is refused while false, so a deployment can never start local fakes or a
    not-ready fleet by accident.
  EOT
  type        = bool
  default     = false
  nullable    = false
}

variable "services_config_path" {
  description = "Path of the deployed services configuration inside the image (SCHOLARCHAIN_SERVICES_CONFIG; Main.scala). The image must contain it (SWO-1 / build-engineer packaging); it holds no secret."
  type        = string
  default     = "/app/config/application.conf"

  validation {
    condition     = can(regex("^/[A-Za-z0-9._/-]+\\.conf$", var.services_config_path))
    error_message = "services_config_path must be an absolute path to a .conf file."
  }
}

variable "cpu_architecture" {
  description = "CPU architecture of the services image (X86_64 or ARM64). Must match the image build platform."
  type        = string
  default     = "X86_64"

  validation {
    condition     = contains(["X86_64", "ARM64"], var.cpu_architecture)
    error_message = "cpu_architecture must be X86_64 or ARM64."
  }
}

variable "task_sizes" {
  description = "Fargate CPU units and memory (MiB) per role; README section 14.7 gives the sizing basis. Each pair must be a valid Fargate combination [U]."
  type = map(object({
    cpu    = number
    memory = number
  }))
  default = {
    "query-api"    = { cpu = 1024, memory = 2048 }
    "query-worker" = { cpu = 1024, memory = 2048 }
    "jobs-api"     = { cpu = 512, memory = 1024 }
    "evidence-api" = { cpu = 512, memory = 1024 }
    "graph-api"    = { cpu = 512, memory = 1024 }
    "explain-api"  = { cpu = 512, memory = 1024 }
  }
  nullable = false

  validation {
    condition     = length(var.task_sizes) == 6 && alltrue([for k in ["query-api", "query-worker", "jobs-api", "evidence-api", "graph-api", "explain-api"] : contains(keys(var.task_sizes), k)])
    error_message = "task_sizes must name exactly the six service roles."
  }

  # Fargate CPU/memory combinations for 0.5, 1 and 2 vCPU [U: ECS Developer Guide, "Fargate task
  # CPU and memory", as remembered]. 512 MiB is not offered (H12-A12: not assumed sufficient).
  validation {
    condition = alltrue([
      for s in values(var.task_sizes) : (
        (s.cpu == 512 && s.memory >= 1024 && s.memory <= 4096 && s.memory % 1024 == 0)
        || (s.cpu == 1024 && s.memory >= 2048 && s.memory <= 8192 && s.memory % 1024 == 0)
        || (s.cpu == 2048 && s.memory >= 4096 && s.memory <= 8192 && s.memory % 1024 == 0)
      )
    ])
    error_message = "task_sizes: cpu 512 with 1024-4096 MiB, cpu 1024 with 2048-8192 MiB, or cpu 2048 with 4096-8192 MiB, in 1024 MiB steps."
  }
}

variable "log_retention_days" {
  description = "Retention of the six service log groups."
  type        = number
  default     = 14

  validation {
    condition     = contains([1, 3, 5, 7, 14, 30, 60, 90], var.log_retention_days)
    error_message = "log_retention_days must be one of 1, 3, 5, 7, 14, 30, 60, 90."
  }
}

variable "ecr_keep_images" {
  description = "Number of most recent images the ECR lifecycle policy keeps (older ones expire; rollback can reach only kept images)."
  type        = number
  default     = 20

  validation {
    condition     = var.ecr_keep_images >= 5 && var.ecr_keep_images <= 100 && floor(var.ecr_keep_images) == var.ecr_keep_images
    error_message = "ecr_keep_images must be a whole number between 5 and 100."
  }
}

variable "container_insights" {
  description = "ECS Container Insights (\"disabled\" by default: it publishes billable custom metrics [U]; \"enabled\" for a measured window)."
  type        = string
  default     = "disabled"

  validation {
    condition     = contains(["disabled", "enabled"], var.container_insights)
    error_message = "container_insights must be disabled or enabled."
  }
}
