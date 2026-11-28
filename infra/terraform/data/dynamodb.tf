# DynamoDB tables of the course environment (STORAGE.md section 4; checked against
# storage-it/dynamodb.tf and STORAGE.md section 18: Phase 10 added no table, only item kinds in
# QuerySession and EvidenceBundle, section 18.1).
#
# - Keys `pk` (S) and `sk` (S) on every table; no GSI or LSI (section 4).
# - On demand (PAY_PER_REQUEST, H12-A8): request volume is small and bursty (loads, test windows),
#   there is no idle charge, and no capacity has to be predicted. Provisioned capacity with
#   autoscaling would bill per hour while idle.
# - TTL on `expiresAt` for QuerySession only (sections 4.3, 18.9: job hints and idempotency records
#   carry `expiresAt`, N, epoch seconds; plans, answers, audits, jobs and traces carry none, and the
#   repository refuses `expiresAt` on a cited item, TTL_ON_CITED_ITEM). No other table has a
#   transient item, so no other table gets TTL. TTL deletes "within a few days" of expiry [V7], so
#   readers already treat an expired item as absent.
# - PITR and deletion protection: `stateful_protection_enabled` (off for the course environment;
#   variables.tf gives the reason; a precondition requires it for cost_guard = persistent).
# - Encryption at rest with the AWS owned key (no server_side_encryption block; no KMS charge).

resource "aws_dynamodb_table" "store" {
  for_each = toset(module.naming.table_suffixes)

  name         = "${local.table_prefix}-${each.key}"
  billing_mode = "PAY_PER_REQUEST"
  hash_key     = "pk"
  range_key    = "sk"

  attribute {
    name = "pk"
    type = "S"
  }

  attribute {
    name = "sk"
    type = "S"
  }

  dynamic "ttl" {
    for_each = each.key == "query-session" ? [1] : []

    content {
      attribute_name = "expiresAt"
      enabled        = true
    }
  }

  point_in_time_recovery {
    enabled = var.stateful_protection_enabled
  }

  deletion_protection_enabled = var.stateful_protection_enabled

  tags = {
    Name = "${local.table_prefix}-${each.key}"
  }

  lifecycle {
    precondition {
      condition     = var.cost_guard != "persistent" || var.stateful_protection_enabled
      error_message = "cost_guard = persistent requires stateful_protection_enabled = true (PITR and deletion protection, H12-A8)."
    }
  }
}
