# ECS cluster, log groups, task definitions and services (H12-A12, H12-A15).

resource "aws_ecs_cluster" "services" {
  name = module.naming.ecs_cluster_name

  setting {
    name  = "containerInsights"
    value = var.container_insights
  }
}

# One log group per role, with retention. The execution role (identity) may write only these
# names (logs:CreateLogStream and PutLogEvents on log-group:<name>:*, identity m5), so the names
# come from `naming`.
resource "aws_cloudwatch_log_group" "service" {
  for_each = local.service_roles

  name              = module.naming.service_log_group_names[each.key]
  retention_in_days = var.log_retention_days
}

# One task definition per role: the same image and command, the role from
# SCHOLARCHAIN_SERVICE_ROLE, the store variables of the aws backend (main.tf), the per-role task
# role (identity), sizing per README section 14.7.
#
# Hardening: read-only root file system with a writable task-local /tmp (the JVM writes
# hsperfdata and temporary files there); non-root user 10001 (docker/services/Dockerfile);
# no privileged mode; init process for signal handling. No container health check: the image's
# tools are [U] (no curl is assumed); ECS treats a RUNNING essential container as healthy and
# reports that to Cloud Map (custom health check, network/ingress.tf). /metrics stays inside the
# task network and is never routed publicly (network/ingress.tf, H12-A15).
resource "aws_ecs_task_definition" "service" {
  for_each = local.service_roles

  family                   = module.naming.task_definition_families[each.key]
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = tostring(var.task_sizes[each.key].cpu)
  memory                   = tostring(var.task_sizes[each.key].memory)
  execution_role_arn       = local.identity.task_execution_role_arn
  task_role_arn            = local.identity.task_role_arns[each.key]

  runtime_platform {
    operating_system_family = "LINUX"
    cpu_architecture        = var.cpu_architecture
  }

  volume {
    name = "tmp"
  }

  container_definitions = jsonencode([
    {
      name                   = local.container_name
      image                  = "${aws_ecr_repository.services.repository_url}:${var.image_tag}"
      essential              = true
      user                   = "10001:10001"
      readonlyRootFilesystem = true
      privileged             = false

      portMappings = [
        {
          containerPort = local.container_port
          protocol      = "tcp"
        },
      ]

      # Role and configuration path, then the store variables of the aws backend (main.tf,
      # local.store_environment; non-secret: names, URIs and an endpoint host only).
      environment = concat(
        [
          { name = "SCHOLARCHAIN_SERVICE_ROLE", value = each.key },
          { name = "SCHOLARCHAIN_SERVICES_CONFIG", value = var.services_config_path },
        ],
        local.store_environment,
      )

      # By ARN only (H12-A7). The value is set by the human outside Terraform (README 13.10).
      secrets = [
        { name = "SCHOLARCHAIN_API_KEY_HASHES", valueFrom = local.api_key_secret_arn },
      ]

      mountPoints = [
        { sourceVolume = "tmp", containerPath = "/tmp", readOnly = false },
      ]

      linuxParameters = {
        initProcessEnabled = true
      }

      # Deploy gate (work order I13-2, SWO-1 implemented by Sv13-1): deploy.sh reads these labels
      # from the Terraform-registered revision (describe-task-definition, no tag call) and refuses
      # a desired count above 0 unless services-backend-ready is "true", the human's reviewed
      # confirmation (variable services_backend_ready) for this image_tag. Non-secret values only.
      # A change of services_backend_ready registers a new revision (skip_destroy keeps the old).
      dockerLabels = {
        "org.scholarchain.services-backend-ready" = tostring(var.services_backend_ready)
        "org.scholarchain.git-sha"                = var.image_tag
      }

      logConfiguration = {
        logDriver = "awslogs"
        options = {
          "awslogs-group"         = aws_cloudwatch_log_group.service[each.key].name
          "awslogs-region"        = local.region
          "awslogs-stream-prefix" = each.key
        }
      }
    },
  ])

  # H13-8 / SWO-9: keep the previous revision ACTIVE when an apply with a new image_tag replaces
  # this resource (a changed container definition forces a new revision), and on a destroy of the
  # root: Terraform then only forgets the revision instead of deregistering it [U: provider 6.73.0
  # argument as remembered, S13-3; confirm in the first runtime plan, which must show
  # skip_destroy = true]. rollback.sh accepts only ACTIVE revisions, so this is what makes a
  # rollback to an earlier Git SHA possible without a new apply. `track_latest` stays unset
  # (HD-16: Terraform is the only registrar; the next plan shows any rollback as drift, HD-5).
  # Retained revisions cost nothing, but they outlive a runtime destroy: the cleanup inventory
  # counts them and README section 14.10 gives the human-only deregister and delete step (O13-4).
  skip_destroy = true

  tags = {
    "service-role" = each.key
    "image-tag"    = var.image_tag
  }
}

# One service per role: independently scalable (separate desired counts), private subnets only
# (H12-A4: no public IP), the `services` group (8080 from the VPC link only; 443 to endpoints) and
# the `neptune-client` group (8182 to Neptune). The deployment circuit breaker rolls a failed
# deployment back to the last working revision.
#
# Terraform is authoritative for the task definition and the desired count: a later plan shows any
# change deploy.sh or rollback.sh made, and the human decides (README section 14.7).
resource "aws_ecs_service" "service" {
  for_each = local.service_roles

  name             = module.naming.ecs_service_names[each.key]
  cluster          = aws_ecs_cluster.services.id
  task_definition  = aws_ecs_task_definition.service[each.key].arn
  desired_count    = var.desired_counts[each.key]
  launch_type      = "FARGATE"
  platform_version = "1.4.0"

  enable_execute_command = false
  propagate_tags         = "SERVICE"
  wait_for_steady_state  = false

  deployment_minimum_healthy_percent = 0
  deployment_maximum_percent         = 100

  deployment_circuit_breaker {
    enable   = true
    rollback = true
  }

  network_configuration {
    subnets          = local.network.app_subnet_ids
    security_groups  = [local.network.security_group_ids.services, local.network.security_group_ids.neptune_client]
    assign_public_ip = false
  }

  dynamic "service_registries" {
    for_each = contains(keys(local.cloud_map_arns), each.key) ? [local.cloud_map_arns[each.key]] : []

    content {
      registry_arn   = service_registries.value
      container_name = local.container_name
      container_port = local.container_port
    }
  }

  tags = {
    "service-role" = each.key
  }

  lifecycle {
    precondition {
      condition     = var.desired_counts[each.key] == 0 || var.services_backend_ready
      error_message = "A desired count above 0 needs services_backend_ready = true: the services' aws backend and deployed configuration (SWO-1) must exist first; local fakes are never deployed."
    }

    precondition {
      condition     = var.desired_counts[each.key] == 0 || local.network.interface_endpoints_enabled
      error_message = "A desired count above 0 needs the network interface endpoints (interface_endpoints_enabled = true): without them no task can pull its image, write logs or read its secret."
    }

    # Every role validates the whole store section at startup, so no role starts without the
    # Neptune endpoint (SERVICES.md section 6.1).
    precondition {
      condition     = var.desired_counts[each.key] == 0 || local.neptune_endpoint != null
      error_message = "A desired count above 0 needs the Neptune cluster endpoint: apply `neptune` with neptune_enabled = true (approved window), then identity with neptune_cluster_resource_id, then plan runtime again. Without SCHOLARCHAIN_STORE_NEPTUNE_ENDPOINT every role fails startup."
    }
  }
}
