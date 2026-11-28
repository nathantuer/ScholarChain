output "dashboard_name" {
  description = "Dashboard name (null while dashboard_enabled = false)."
  value       = one(aws_cloudwatch_dashboard.main[*].dashboard_name)
}

output "alarm_names" {
  description = "Names of the alarms created (empty while alarms_enabled = false)."
  value = concat(
    aws_cloudwatch_metric_alarm.embedding_dlq[*].alarm_name,
    [for a in aws_cloudwatch_metric_alarm.pipeline_failed : a.alarm_name],
    [for a in aws_cloudwatch_metric_alarm.dynamodb_throttles : a.alarm_name],
    [for a in aws_cloudwatch_metric_alarm.ecs_memory : a.alarm_name],
    aws_cloudwatch_metric_alarm.api_5xx[*].alarm_name,
    aws_cloudwatch_metric_alarm.neptune_cpu[*].alarm_name,
  )
}
