# SQS for SqsWorkQueue (STORAGE.md section 16.4: lease -> ReceiveMessage with a visibility
# timeout, ack -> DeleteMessage, receiveCount -> ApproximateReceiveCount, dead letter -> redrive
# policy). Integrated in Phase 13 (SWO-3, H13-15): storage's SqsWorkQueue and SqsBatchProducer,
# `RagCorpusMain ingest --queue sqs`, run by the human under the `data` embedding-ingest role, the
# only role with SQS actions on these two queues (data/iam.tf; no PurgeQueue, no redrive action).
# The query worker keeps its DynamoDB job claim. An empty queue has no hourly charge (requests
# only [U]).
#
# Encryption: SQS-managed SSE (no KMS key, H12-A7). TLS-only queue policies.

resource "aws_sqs_queue" "embedding_dlq" {
  name                      = module.naming.embedding_dlq_name
  message_retention_seconds = 1209600 # 14 days: time to inspect dead-lettered batches
  sqs_managed_sse_enabled   = true
}

resource "aws_sqs_queue" "embedding" {
  name                       = module.naming.embedding_queue_name
  visibility_timeout_seconds = var.embedding_queue_visibility_timeout_seconds
  message_retention_seconds  = 345600 # 4 days
  receive_wait_time_seconds  = 20     # long polling: fewer empty receives
  sqs_managed_sse_enabled    = true

  redrive_policy = jsonencode({
    deadLetterTargetArn = aws_sqs_queue.embedding_dlq.arn
    maxReceiveCount     = var.embedding_max_receives
  })
}

# Only the embedding queue may use the DLQ.
resource "aws_sqs_queue_redrive_allow_policy" "embedding_dlq" {
  queue_url = aws_sqs_queue.embedding_dlq.id

  redrive_allow_policy = jsonencode({
    redrivePermission = "byQueue"
    sourceQueueArns   = [aws_sqs_queue.embedding.arn]
  })
}

data "aws_iam_policy_document" "tls_only" {
  for_each = {
    embedding     = aws_sqs_queue.embedding.arn
    embedding_dlq = aws_sqs_queue.embedding_dlq.arn
  }

  statement {
    sid       = "DenyInsecureTransport"
    effect    = "Deny"
    actions   = ["sqs:*"]
    resources = [each.value]

    principals {
      type        = "*"
      identifiers = ["*"]
    }

    condition {
      test     = "Bool"
      variable = "aws:SecureTransport"
      values   = ["false"]
    }
  }
}

resource "aws_sqs_queue_policy" "embedding" {
  queue_url = aws_sqs_queue.embedding.id
  policy    = data.aws_iam_policy_document.tls_only["embedding"].json
}

resource "aws_sqs_queue_policy" "embedding_dlq" {
  queue_url = aws_sqs_queue.embedding_dlq.id
  policy    = data.aws_iam_policy_document.tls_only["embedding_dlq"].json
}
