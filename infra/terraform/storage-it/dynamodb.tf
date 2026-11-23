# DynamoDB tables (STORAGE.md section 4). Exact keys: partition key `pk` (S) and sort key `sk`
# (S) on every table ("Key attributes are generic `pk` and `sk` (strings) so the key schema never
# changes"). On demand (PAY_PER_REQUEST). No GSI or LSI ("no secondary index", section 4). No TTL
# ("TTL: none" for every table; QuerySession has no TTL attribute and TTL is not enabled, section
# 4.3). Point-in-time recovery is the infra choice of section 4: off, because this is a disposable
# integration stack destroyed after each test window (PITR bills per GB-month while enabled).
# Deletion protection off so the human's destroy completes; deleting a table is the human's data
# deletion (docs/agents.md section 5).

resource "aws_dynamodb_table" "store" {
  for_each = local.table_suffixes

  name         = "${var.table_prefix}-${each.key}"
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

  point_in_time_recovery {
    enabled = false
  }

  # No server_side_encryption block: DynamoDB always encrypts at rest, by default with the AWS
  # owned key (no KMS charge, no key policy to manage).

  deletion_protection_enabled = false

  tags = {
    Name = "${var.table_prefix}-${each.key}"
  }
}
