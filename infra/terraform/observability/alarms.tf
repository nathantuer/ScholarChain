# Alarms (behind alarms_enabled). All on AWS-emitted metrics; missing data is not breaching, so an
# idle environment (desired counts 0, no queue traffic) stays OK. Actions: alarm_action_arns only.

locals {
  alarm_common = {
    actions_enabled = length(var.alarm_action_arns) > 0
    alarm_actions   = var.alarm_action_arns
    ok_actions      = var.alarm_action_arns
  }
}

# A dead-lettered embedding batch (STORAGE.md section 16.4 design; no traffic until SWO-3).
resource "aws_cloudwatch_metric_alarm" "embedding_dlq" {
  count = var.alarms_enabled ? 1 : 0

  alarm_name          = "${module.naming.name_prefix}-embedding-dlq-not-empty"
  alarm_description   = "A message reached the embedding dead-letter queue."
  namespace           = "AWS/SQS"
  metric_name         = "ApproximateNumberOfMessagesVisible"
  dimensions          = { QueueName = local.dlq }
  statistic           = "Maximum"
  period              = 300
  evaluation_periods  = 1
  threshold           = 1
  comparison_operator = "GreaterThanOrEqualToThreshold"
  treat_missing_data  = "notBreaching"
  actions_enabled     = local.alarm_common.actions_enabled
  alarm_actions       = local.alarm_common.alarm_actions
  ok_actions          = local.alarm_common.ok_actions
}

resource "aws_cloudwatch_metric_alarm" "pipeline_failed" {
  for_each = var.alarms_enabled ? toset(["ExecutionsFailed", "ExecutionsTimedOut"]) : toset([])

  alarm_name          = "${module.naming.name_prefix}-pipeline-${lower(each.key)}"
  alarm_description   = "A bounded-pipeline execution ended ${each.key}."
  namespace           = "AWS/States"
  metric_name         = each.key
  dimensions          = { StateMachineArn = local.state_machine_arn }
  statistic           = "Sum"
  period              = 300
  evaluation_periods  = 1
  threshold           = 1
  comparison_operator = "GreaterThanOrEqualToThreshold"
  treat_missing_data  = "notBreaching"
  actions_enabled     = local.alarm_common.actions_enabled
  alarm_actions       = local.alarm_common.alarm_actions
  ok_actions          = local.alarm_common.ok_actions
}

# Throttling on any of the six tables, as one metric-math alarm per direction (6 metrics each).
resource "aws_cloudwatch_metric_alarm" "dynamodb_throttles" {
  for_each = var.alarms_enabled ? toset(["ReadThrottleEvents", "WriteThrottleEvents"]) : toset([])

  alarm_name          = "${module.naming.name_prefix}-dynamodb-${lower(each.key)}"
  alarm_description   = "DynamoDB ${each.key} on a ScholarChain table (on-demand tables throttle only at account or partition limits)."
  evaluation_periods  = 1
  threshold           = 1
  comparison_operator = "GreaterThanOrEqualToThreshold"
  treat_missing_data  = "notBreaching"
  actions_enabled     = local.alarm_common.actions_enabled
  alarm_actions       = local.alarm_common.alarm_actions
  ok_actions          = local.alarm_common.ok_actions

  metric_query {
    id          = "total"
    expression  = "SUM(METRICS())"
    label       = "${each.key} (all tables)"
    return_data = true
  }

  dynamic "metric_query" {
    for_each = { for i, t in local.tables : "t${i}" => t }

    content {
      id = metric_query.key

      metric {
        namespace   = "AWS/DynamoDB"
        metric_name = each.key
        dimensions  = { TableName = metric_query.value }
        stat        = "Sum"
        period      = 300
      }
    }
  }
}

# Memory pressure of the two workflow roles (the sizing assumption of README section 14.7).
resource "aws_cloudwatch_metric_alarm" "ecs_memory" {
  for_each = var.alarms_enabled ? toset(["query-api", "query-worker"]) : toset([])

  alarm_name          = "${module.naming.name_prefix}-${each.key}-memory-high"
  alarm_description   = "ECS MemoryUtilization of ${each.key} above 90 percent for 10 minutes (revisit task_sizes)."
  namespace           = "AWS/ECS"
  metric_name         = "MemoryUtilization"
  dimensions          = { ClusterName = local.ecs_cluster, ServiceName = local.ecs_services[each.key] }
  statistic           = "Maximum"
  period              = 300
  evaluation_periods  = 2
  threshold           = 90
  comparison_operator = "GreaterThanThreshold"
  treat_missing_data  = "notBreaching"
  actions_enabled     = local.alarm_common.actions_enabled
  alarm_actions       = local.alarm_common.alarm_actions
  ok_actions          = local.alarm_common.ok_actions
}

resource "aws_cloudwatch_metric_alarm" "api_5xx" {
  count = var.alarms_enabled && local.http_api_id != null ? 1 : 0

  alarm_name          = "${module.naming.name_prefix}-http-api-5xx"
  alarm_description   = "HTTP API 5xx responses above the threshold in 5 minutes."
  namespace           = "AWS/ApiGateway"
  metric_name         = "5xx"
  dimensions          = { ApiId = local.http_api_id, Stage = "$default" }
  statistic           = "Sum"
  period              = 300
  evaluation_periods  = 1
  threshold           = var.api_5xx_threshold
  comparison_operator = "GreaterThanOrEqualToThreshold"
  treat_missing_data  = "notBreaching"
  actions_enabled     = local.alarm_common.actions_enabled
  alarm_actions       = local.alarm_common.alarm_actions
  ok_actions          = local.alarm_common.ok_actions
}

resource "aws_cloudwatch_metric_alarm" "neptune_cpu" {
  count = var.alarms_enabled && var.neptune_monitoring_enabled ? 1 : 0

  alarm_name          = "${module.naming.name_prefix}-neptune-cpu-high"
  alarm_description   = "Neptune CPUUtilization above 80 percent for 10 minutes (the instance is the smallest class)."
  namespace           = "AWS/Neptune"
  metric_name         = "CPUUtilization"
  dimensions          = { DBClusterIdentifier = local.neptune_cluster }
  statistic           = "Maximum"
  period              = 300
  evaluation_periods  = 2
  threshold           = 80
  comparison_operator = "GreaterThanThreshold"
  treat_missing_data  = "notBreaching"
  actions_enabled     = local.alarm_common.actions_enabled
  alarm_actions       = local.alarm_common.alarm_actions
  ok_actions          = local.alarm_common.ok_actions
}
