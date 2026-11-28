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
  description = "Path of the live `base` root's local state, read-only (subnet ID, from which the VPC is found; bucket name)."
  type        = string
  default     = "../base/terraform.tfstate"
}

variable "availability_zones" {
  description = "The two Availability Zones of the application and data subnets (H12-A4: at least two)."
  type        = list(string)
  default     = ["us-east-2a", "us-east-2b"]

  validation {
    condition     = length(var.availability_zones) == 2 && length(distinct(var.availability_zones)) == 2 && alltrue([for z in var.availability_zones : can(regex("^us-east-2[a-z]$", z))])
    error_message = "availability_zones must be two different us-east-2 zones."
  }
}

# CIDR plan of the base VPC 10.42.0.0/16 (README section 13.2):
#   10.42.0.0/24   base public subnet (EMR, live)
#   10.42.16.0/24, 10.42.17.0/24   neptune-it private IT subnets (never applied)
#   10.42.32.0/24, 10.42.33.0/24   this root: application subnets
#   10.42.48.0/24, 10.42.49.0/24   this root: data subnets
# The validations keep this root inside 10.42.32.0 - 10.42.63.255, which overlaps none of the
# three existing blocks.

variable "app_subnet_cidrs" {
  description = "CIDR blocks of the two private application subnets (ECS tasks, VPC link, interface endpoints), one per AZ."
  type        = list(string)
  default     = ["10.42.32.0/24", "10.42.33.0/24"]

  validation {
    condition     = length(var.app_subnet_cidrs) == 2 && length(distinct(var.app_subnet_cidrs)) == 2 && alltrue([for c in var.app_subnet_cidrs : can(regex("^10\\.42\\.(3[2-9]|[45][0-9]|6[0-3])\\.0/24$", c))])
    error_message = "app_subnet_cidrs must be two different /24 blocks inside 10.42.32.0-10.42.63.255 (no overlap with 10.42.0.0/24, 10.42.16.0/24, 10.42.17.0/24)."
  }
}

variable "data_subnet_cidrs" {
  description = "CIDR blocks of the two private data subnets (production Neptune subnet group, I12-2), one per AZ."
  type        = list(string)
  default     = ["10.42.48.0/24", "10.42.49.0/24"]

  validation {
    condition     = length(var.data_subnet_cidrs) == 2 && length(distinct(var.data_subnet_cidrs)) == 2 && alltrue([for c in var.data_subnet_cidrs : can(regex("^10\\.42\\.(3[2-9]|[45][0-9]|6[0-3])\\.0/24$", c))])
    error_message = "data_subnet_cidrs must be two different /24 blocks inside 10.42.32.0-10.42.63.255 (no overlap with 10.42.0.0/24, 10.42.16.0/24, 10.42.17.0/24)."
  }
}

variable "interface_endpoints_enabled" {
  description = <<-EOT
    Create the interface VPC endpoints of `interface_endpoint_services` (billed per endpoint, per
    AZ, per hour, plus per GB; prices [U], README section 13.4). Default false: nothing in the
    private subnets can reach ECR, CloudWatch Logs, Secrets Manager, S3 Vectors or Bedrock, so no
    ECS task can start. Set true only for an approved runtime window, together with ECS desired
    counts above 0 (I12-2), and back to false at the end of the window.
  EOT
  type        = bool
  default     = false
  nullable    = false
}

variable "interface_endpoint_services" {
  description = <<-EOT
    Short service names of the interface endpoints (com.amazonaws.us-east-2.<name>). Default: the
    runtime dependencies of the ECS services (README section 13.3). `sts`, `sqs`, `monitoring` and
    `states` are allowed but not needed by any implemented code today.
  EOT
  type        = set(string)
  default     = ["ecr.api", "ecr.dkr", "logs", "secretsmanager", "s3vectors", "bedrock-runtime"]
  nullable    = false

  validation {
    condition     = alltrue([for s in var.interface_endpoint_services : contains(["ecr.api", "ecr.dkr", "logs", "secretsmanager", "sts", "s3vectors", "bedrock-runtime", "sqs", "monitoring", "states"], s)])
    error_message = "interface_endpoint_services entries must be among ecr.api, ecr.dkr, logs, secretsmanager, sts, s3vectors, bedrock-runtime, sqs, monitoring, states."
  }
}

variable "interface_endpoint_az_count" {
  description = <<-EOT
    Number of AZs (1 or 2) in which each interface endpoint gets a network interface. 1 (default)
    halves the hourly endpoint charge; tasks in the other AZ reach the endpoint across AZs (an
    inter-AZ data charge, and no endpoint if that AZ fails). Use 2 for a persistent environment.
  EOT
  type        = number
  default     = 1

  validation {
    condition     = contains([1, 2], var.interface_endpoint_az_count)
    error_message = "interface_endpoint_az_count must be 1 or 2."
  }
}

variable "ingress_enabled" {
  description = <<-EOT
    Create the public ingress: the Cloud Map private DNS namespace and one Cloud Map service per
    routed role, the API Gateway HTTP API with its VPC link, integrations, routes, $default stage
    and access-log group. Default false. Idle cost: the namespace's Route 53 private hosted zone
    (monthly) [U]; requests are billed per call [U] (README section 13.6).
  EOT
  type        = bool
  default     = false
  nullable    = false
}

variable "api_throttling_rate_limit" {
  description = "Steady-state request rate limit of the $default stage (requests per second). Bounds the request cost of the public endpoint; the services also rate-limit per key (20/s, burst 40)."
  type        = number
  default     = 10

  validation {
    condition     = var.api_throttling_rate_limit >= 1 && var.api_throttling_rate_limit <= 100
    error_message = "api_throttling_rate_limit must be between 1 and 100."
  }
}

variable "api_throttling_burst_limit" {
  description = "Burst limit of the $default stage."
  type        = number
  default     = 20

  validation {
    condition     = var.api_throttling_burst_limit >= 1 && var.api_throttling_burst_limit <= 200
    error_message = "api_throttling_burst_limit must be between 1 and 200."
  }
}

variable "api_integration_timeout_ms" {
  description = <<-EOT
    Integration timeout of every route. The HTTP API maximum is 30,000 ms [U]. The query-api
    synchronous deadline is also 30 s (SERVICES.md section 4, query.sync-timeout-ms), so a query
    that uses its whole deadline is cut by the gateway first (README section 13.7, item C4).
  EOT
  type        = number
  default     = 30000

  validation {
    condition     = var.api_integration_timeout_ms >= 50 && var.api_integration_timeout_ms <= 30000
    error_message = "api_integration_timeout_ms must be between 50 and 30000."
  }
}

variable "log_retention_days" {
  description = "Retention of the HTTP API access-log group."
  type        = number
  default     = 14

  validation {
    condition     = contains([1, 3, 5, 7, 14, 30, 60, 90], var.log_retention_days)
    error_message = "log_retention_days must be one of 1, 3, 5, 7, 14, 30, 60, 90."
  }
}
