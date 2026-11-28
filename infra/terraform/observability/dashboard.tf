# One dashboard (behind dashboard_enabled). Every widget shows a metric that AWS emits for the
# resource itself (README section 14.8, "emitted by AWS"); the last widget lists what needs later
# application integration, so the dashboard never suggests that those numbers exist.

locals {
  ecs_widgets = [
    for metric in ["CPUUtilization", "MemoryUtilization"] : {
      type   = "metric"
      width  = 12
      height = 6
      properties = {
        title   = "ECS ${metric} by service (AWS/ECS; data only while tasks run)"
        region  = local.region
        stat    = "Maximum"
        period  = 300
        metrics = [for r in sort(keys(local.ecs_services)) : ["AWS/ECS", metric, "ClusterName", local.ecs_cluster, "ServiceName", local.ecs_services[r]]]
      }
    }
  ]

  dynamodb_widgets = [
    for pair in [["ConsumedReadCapacityUnits", "ReadThrottleEvents"], ["ConsumedWriteCapacityUnits", "WriteThrottleEvents"]] : {
      type   = "metric"
      width  = 12
      height = 6
      properties = {
        title  = "DynamoDB ${pair[0]} and ${pair[1]} (AWS/DynamoDB)"
        region = local.region
        stat   = "Sum"
        period = 300
        metrics = concat(
          [for t in local.tables : ["AWS/DynamoDB", pair[0], "TableName", t]],
          [for t in local.tables : ["AWS/DynamoDB", pair[1], "TableName", t]],
        )
      }
    }
  ]

  sqs_widget = {
    type   = "metric"
    width  = 12
    height = 6
    properties = {
      title  = "SQS embedding queue and DLQ (AWS/SQS; no producer or consumer until SWO-3)"
      region = local.region
      stat   = "Maximum"
      period = 300
      metrics = [
        ["AWS/SQS", "ApproximateNumberOfMessagesVisible", "QueueName", local.queue],
        ["AWS/SQS", "ApproximateAgeOfOldestMessage", "QueueName", local.queue],
        ["AWS/SQS", "ApproximateNumberOfMessagesVisible", "QueueName", local.dlq],
      ]
    }
  }

  states_widget = {
    type   = "metric"
    width  = 12
    height = 6
    properties = {
      title  = "Step Functions bounded pipeline (AWS/States)"
      region = local.region
      stat   = "Sum"
      period = 300
      metrics = [
        for m in ["ExecutionsStarted", "ExecutionsSucceeded", "ExecutionsFailed", "ExecutionsTimedOut"] :
        ["AWS/States", m, "StateMachineArn", local.state_machine_arn]
      ]
    }
  }

  api_widgets = local.http_api_id == null ? [] : [
    {
      type   = "metric"
      width  = 12
      height = 6
      properties = {
        title  = "HTTP API requests and errors (AWS/ApiGateway)"
        region = local.region
        stat   = "Sum"
        period = 300
        metrics = [
          for m in ["Count", "4xx", "5xx"] : ["AWS/ApiGateway", m, "ApiId", local.http_api_id, "Stage", "$default"]
        ]
      }
    },
    {
      type   = "metric"
      width  = 12
      height = 6
      properties = {
        title  = "HTTP API latency, p99 (AWS/ApiGateway; gateway-measured, not the services' own)"
        region = local.region
        stat   = "p99"
        period = 300
        metrics = [
          for m in ["Latency", "IntegrationLatency"] : ["AWS/ApiGateway", m, "ApiId", local.http_api_id, "Stage", "$default"]
        ]
      }
    },
  ]

  neptune_widgets = !var.neptune_monitoring_enabled ? [] : [
    {
      type   = "metric"
      width  = 12
      height = 6
      properties = {
        title  = "Neptune (AWS/Neptune)"
        region = local.region
        stat   = "Maximum"
        period = 300
        metrics = [
          for m in ["CPUUtilization", "MainRequestQueuePendingRequests", "GremlinRequestsPerSec", "OpenCypherRequestsPerSec"] :
          ["AWS/Neptune", m, "DBClusterIdentifier", local.neptune_cluster]
        ]
      }
    },
  ]

  # EMR metrics exist per cluster (JobFlowId), so a run's widgets need its ID (Phase 15).
  emr_widgets = var.emr_cluster_id == null ? [] : [
    {
      type   = "metric"
      width  = 24
      height = 6
      properties = {
        title  = "EMR ${var.emr_cluster_id}: nodes, YARN and idleness (AWS/ElasticMapReduce)"
        region = local.region
        stat   = "Average"
        period = 300
        metrics = [
          for m in ["CoreNodesRunning", "CoreNodesRequested", "YARNMemoryAvailablePercentage", "ContainerPending", "AppsRunning", "IsIdle"] :
          ["AWS/ElasticMapReduce", m, "JobFlowId", var.emr_cluster_id]
        ]
      }
    },
  ]

  integration_note = {
    type   = "text"
    width  = 24
    height = 5
    properties = {
      markdown = join("\n", [
        "### Not on this dashboard: needs later integration (README section 14.8)",
        "- Service metrics (requests, latency per route, pools, breakers, jobs, worker outcomes): the services expose them only on the authenticated /metrics endpoint (Prometheus text, `read` scope). CloudWatch does not scrape it; no collector is deployed, and /metrics is never routed publicly.",
        "- LLM usage (input and output tokens, model calls): recorded per query in the audit (`audit.inputTokens`, `outputTokens`), not published as a metric.",
        "- S3 Vectors client metrics (query latency, vectors returned) and storage retries: not instrumented as metrics.",
        "- API latency measured by the services: in /metrics only (`scholarchain_http_request_duration_seconds`); the gateway latency above is AWS's own.",
      ])
    }
  }

  widgets = concat(
    local.ecs_widgets,
    local.api_widgets,
    local.dynamodb_widgets,
    [local.sqs_widget, local.states_widget],
    local.neptune_widgets,
    local.emr_widgets,
    [local.integration_note],
  )
}

resource "aws_cloudwatch_dashboard" "main" {
  count = var.dashboard_enabled ? 1 : 0

  dashboard_name = module.naming.dashboard_name
  dashboard_body = jsonencode({ widgets = local.widgets })
}
