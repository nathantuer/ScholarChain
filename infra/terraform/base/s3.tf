# The run bucket. Prefixes (a convention, enforced by the instance-role policy in iam.tf):
#   input/         Hadoop curated tree and entity-resolution run (read-only to the cluster)
#   jars/          the GraphRun assembly jar (read-only to the cluster)
#   config/        the GraphRun configuration (read-only to the cluster)
#   output/        graph roots written by GraphRun (read-write)
#   work/          scratch (read-write)
#   emr-logs/      EMR log URI (read-write; expires after var.log_retention_days)
#   spark-events/  Spark event logs (read-write; never expired by lifecycle, so the zero-byte
#                  folder marker below stays; removed when the human empties the bucket)
#
# The only object this root creates is the zero-byte folder marker `spark-events/` (review R-I2
# F1). Spark's event-log writer checks at SparkContext start that spark.eventLog.dir is an
# existing directory and fails otherwise; an S3 "folder" exists for the S3 file systems only when
# an object is at or under the prefix. EMR creates emr-logs/ itself, and GraphRun creates its own
# output folders, so spark-events/ is the only prefix that must exist before the run. The marker
# is a Terraform resource, so `terraform destroy` of `base` removes it (the human empties the rest
# of the bucket first, README section 6.2).

resource "aws_s3_bucket" "run" {
  # A generated suffix keeps the name globally unique without writing the account ID anywhere.
  bucket_prefix = "scholarchain-emr-run-"

  # Emptying the bucket is a human data deletion (docs/agents.md section 5). A destroy of `base`
  # fails while any object remains, by design.
  force_destroy = false
}

resource "aws_s3_bucket_ownership_controls" "run" {
  bucket = aws_s3_bucket.run.id

  rule {
    object_ownership = "BucketOwnerEnforced"
  }
}

resource "aws_s3_bucket_public_access_block" "run" {
  bucket = aws_s3_bucket.run.id

  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_server_side_encryption_configuration" "run" {
  bucket = aws_s3_bucket.run.id

  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm = "AES256"
    }
    # No bucket_key_enabled: S3 Bucket Keys reduce KMS request costs and have no effect under
    # SSE-S3 (AES256), so the setting is left out (review R-I2 F11).
  }
}

resource "aws_s3_bucket_versioning" "run" {
  bucket = aws_s3_bucket.run.id

  versioning_configuration {
    # Versioning off (work order I2). "Disabled" is valid only for a bucket that was never
    # versioned, which is the case for a bucket created by this root.
    status = "Disabled"
  }
}

resource "aws_s3_bucket_lifecycle_configuration" "run" {
  bucket = aws_s3_bucket.run.id

  rule {
    id     = "expire-emr-logs"
    status = "Enabled"

    filter {
      prefix = "emr-logs/"
    }

    expiration {
      days = var.log_retention_days
    }
  }

  # No rule expires anything under spark-events/ (review R-P1 F1, decision O26): the zero-byte
  # folder marker spark-events/ (aws_s3_object.spark_events_marker) must never expire. Spark event
  # logs stay until the human empties the bucket at the end of the phase (README section 6.2).
  # The abort rule below has an empty filter but no expiration, so it never deletes an object.

  rule {
    id     = "abort-incomplete-multipart-uploads"
    status = "Enabled"

    filter {}

    abort_incomplete_multipart_upload {
      days_after_initiation = 1
    }
  }
}

data "aws_iam_policy_document" "run_bucket" {
  statement {
    sid     = "DenyInsecureTransport"
    effect  = "Deny"
    actions = ["s3:*"]
    resources = [
      aws_s3_bucket.run.arn,
      "${aws_s3_bucket.run.arn}/*",
    ]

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

  statement {
    sid     = "DenyTlsBelow12"
    effect  = "Deny"
    actions = ["s3:*"]
    resources = [
      aws_s3_bucket.run.arn,
      "${aws_s3_bucket.run.arn}/*",
    ]

    principals {
      type        = "*"
      identifiers = ["*"]
    }

    condition {
      test     = "NumericLessThan"
      variable = "s3:TlsVersion"
      values   = ["1.2"]
    }
  }
}

resource "aws_s3_bucket_policy" "run" {
  bucket = aws_s3_bucket.run.id
  policy = data.aws_iam_policy_document.run_bucket.json

  # The public access block must exist first, so the policy is evaluated against it.
  depends_on = [aws_s3_bucket_public_access_block.run]
}

# Zero-byte folder marker for spark.eventLog.dir (see the header). A key ending in "/" with no
# content is what the S3 console's "Create folder" writes; both S3A and EMRFS treat it as an
# existing directory. Created after the encryption, ownership and policy settings, so it is stored
# under them. emr-run reads it at plan time and refuses to plan without it.
resource "aws_s3_object" "spark_events_marker" {
  bucket       = aws_s3_bucket.run.id
  key          = "spark-events/"
  content      = ""
  content_type = "application/x-directory"

  depends_on = [
    aws_s3_bucket_server_side_encryption_configuration.run,
    aws_s3_bucket_ownership_controls.run,
    aws_s3_bucket_policy.run,
  ]
}
