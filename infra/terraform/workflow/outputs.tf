output "state_machine_arn" {
  description = "Bounded-pipeline state machine (input of run-bounded-pipeline.sh, I12-3)."
  value       = aws_sfn_state_machine.pipeline.arn
}

output "state_machine_log_group_name" {
  description = "State machine log group."
  value       = aws_cloudwatch_log_group.states.name
}

output "embedding_queue_url" {
  description = "Embedding queue URL (no consumer yet, SWO-3)."
  value       = aws_sqs_queue.embedding.id
}

output "embedding_queue_name" {
  description = "Embedding queue name."
  value       = aws_sqs_queue.embedding.name
}

output "embedding_dlq_name" {
  description = "Embedding dead-letter queue name."
  value       = aws_sqs_queue.embedding_dlq.name
}
