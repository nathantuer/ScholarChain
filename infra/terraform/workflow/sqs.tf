# SQS for the designed SqsWorkQueue (STORAGE.md section 16.4: lease -> ReceiveMessage with a
# visibility timeout, ack -> DeleteMessage, receiveCount -> ApproximateReceiveCount, dead letter ->
# redrive policy). NOT BUILT: no application code sends to or reads these queues, and no role is
# granted any SQS action (application integration is SWO-3, H12-A14). They exist so the queue
# contract (names, redrive, retention, encryption) is reviewed before the integration. An empty
# queue has no hourly charge (requests only [U]).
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
