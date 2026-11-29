output "state_machine_arn" {
  description = "Bounded-pipeline state machine (input of run-bounded-pipeline.sh, I12-3)."
  value       = aws_sfn_state_machine.pipeline.arn
}

output "state_machine_log_group_name" {
  description = "State machine log group."
  value       = aws_cloudwatch_log_group.states.name
}

output "embedding_queue_url" {
  description = "Embedding queue URL: SCHOLARCHAIN_STORE_QUEUE_EMBEDDING_URL of `RagCorpusMain ingest --queue sqs` (SWO-3, H13-15)."
  value       = aws_sqs_queue.embedding.id
}

output "embedding_queue_arn" {
  description = "Embedding queue ARN (the `data` embedding-ingest role is granted on the same ARN, built from modules/naming)."
  value       = aws_sqs_queue.embedding.arn
}

output "embedding_queue_name" {
  description = "Embedding queue name."
  value       = aws_sqs_queue.embedding.name
}

output "embedding_dlq_url" {
  description = "Embedding dead-letter queue URL: SCHOLARCHAIN_STORE_QUEUE_EMBEDDING_DLQ_URL."
  value       = aws_sqs_queue.embedding_dlq.id
}

output "embedding_dlq_arn" {
  description = "Embedding dead-letter queue ARN."
  value       = aws_sqs_queue.embedding_dlq.arn
}

output "embedding_dlq_name" {
  description = "Embedding dead-letter queue name."
  value       = aws_sqs_queue.embedding_dlq.name
}
