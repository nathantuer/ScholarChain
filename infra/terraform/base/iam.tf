# IAM for one EMR on EC2 cluster (emr-spark-8.2.0). Security-sensitive: human security review
# (docs/agents.md section 5). The account ID comes from the caller identity at plan time and is
# never written in this repository.

data "aws_caller_identity" "current" {}

data "aws_partition" "current" {}

locals {
  account_id = data.aws_caller_identity.current.account_id
  partition  = data.aws_partition.current.partition
  region     = "us-east-2"

  # Tag required by AmazonEMRServicePolicy_v2 on the cluster, the subnet and the security groups.
  emr_managed_policy_tag = {
    "for-use-with-amazon-emr-managed-policies" = "true"
  }
}

# ---------------------------------------------------------------------------------------------
# EMR service role
# ---------------------------------------------------------------------------------------------

data "aws_iam_policy_document" "emr_service_trust" {
  statement {
    effect  = "Allow"
    actions = ["sts:AssumeRole"]

    principals {
      type        = "Service"
      identifiers = ["elasticmapreduce.amazonaws.com"]
    }

    # Confused-deputy protection: only EMR acting for this account in us-east-2.
    condition {
      test     = "StringEquals"
      variable = "aws:SourceAccount"
      values   = [local.account_id]
    }

    condition {
      test     = "ArnLike"
      variable = "aws:SourceArn"
      values   = ["arn:${local.partition}:elasticmapreduce:${local.region}:${local.account_id}:*"]
    }
  }
}

resource "aws_iam_role" "emr_service" {
  name_prefix        = "scholarchain-emr-service-"
  description        = "ScholarChain EMR service role (AmazonEMRServicePolicy_v2)"
  assume_role_policy = data.aws_iam_policy_document.emr_service_trust.json
}

resource "aws_iam_role_policy_attachment" "emr_service_v2" {
  role       = aws_iam_role.emr_service.name
  policy_arn = "arn:${local.partition}:iam::aws:policy/service-role/AmazonEMRServicePolicy_v2"
}

data "aws_iam_policy_document" "emr_service_pass_instance_role" {
  statement {
    sid       = "PassInstanceRoleToEc2"
    effect    = "Allow"
    actions   = ["iam:PassRole"]
    resources = [aws_iam_role.emr_instance.arn]

    condition {
      test     = "StringEquals"
      variable = "iam:PassedToService"
      values   = ["ec2.amazonaws.com"]
    }
  }
}

resource "aws_iam_role_policy" "emr_service_pass_instance_role" {
  name   = "pass-instance-role"
  role   = aws_iam_role.emr_service.id
  policy = data.aws_iam_policy_document.emr_service_pass_instance_role.json
}

# ---------------------------------------------------------------------------------------------
# EC2 instance role and instance profile (least privilege; no AmazonElasticMapReduceforEC2Role)
# ---------------------------------------------------------------------------------------------

data "aws_iam_policy_document" "emr_instance_trust" {
  statement {
    effect  = "Allow"
    actions = ["sts:AssumeRole"]

    principals {
      type        = "Service"
      identifiers = ["ec2.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "emr_instance" {
  name_prefix        = "scholarchain-emr-ec2-"
  description        = "ScholarChain EMR EC2 instance role (run bucket only)"
  assume_role_policy = data.aws_iam_policy_document.emr_instance_trust.json
}

data "aws_iam_policy_document" "emr_instance_s3" {
  # Bucket-level calls. ListBucket: listings by EMRFS, S3A and the log pusher.
  # GetBucketLocation: region lookups by EMRFS and the EMR log pusher (addition to the work
  # order; read-only metadata). ListBucketMultipartUploads: S3A and the S3A committers list
  # pending uploads under a path before abort (addition to the work order; bucket-scoped).
  statement {
    sid    = "BucketLevel"
    effect = "Allow"
    actions = [
      "s3:ListBucket",
      "s3:GetBucketLocation",
      "s3:ListBucketMultipartUploads",
    ]
    resources = [aws_s3_bucket.run.arn]
  }

  statement {
    sid     = "ReadInputsJarsConfig"
    effect  = "Allow"
    actions = ["s3:GetObject"]
    resources = [
      "${aws_s3_bucket.run.arn}/input/*",
      "${aws_s3_bucket.run.arn}/jars/*",
      "${aws_s3_bucket.run.arn}/config/*",
    ]
  }

  statement {
    sid    = "ReadWriteRunPrefixes"
    effect = "Allow"
    actions = [
      "s3:GetObject",
      "s3:PutObject",
      "s3:DeleteObject",
      "s3:AbortMultipartUpload",
      "s3:ListMultipartUploadParts",
    ]
    resources = [
      "${aws_s3_bucket.run.arn}/output/*",
      "${aws_s3_bucket.run.arn}/work/*",
      "${aws_s3_bucket.run.arn}/emr-logs/*",
      "${aws_s3_bucket.run.arn}/spark-events/*",
    ]
  }

  # Review R-I2R N1. S3A and EMRFS probe a directory path by first sending a HEAD (GetObject
  # permission) to the bare key without a trailing slash, for example `spark-events`. Without
  # s3:GetObject on that exact key, S3 answers 403 instead of 404, and S3A/EMRFS treat 403 as an
  # error, so Spark could fail at the event-log folder check. Exact keys only (no wildcard): this
  # grants a read of four object names that never hold data, nothing under other prefixes. The
  # keys `input`, `jars`, `config` and `emr-logs` are not probed bare by the run (inputs are read
  # by listing below `input/hadoop` and `input/er`, whose bare keys are covered by `input/*`).
  # Review R-P1 F2 (unverified, from the reviewer's knowledge): EMRFS may also probe the legacy
  # folder key `spark-events_$folder$` for the s3:// event-log directory, so that one exact key is
  # added. A `$` not followed by `{` is literal in HCL, so the key needs no escape.
  statement {
    sid     = "HeadBareDirectoryKeys"
    effect  = "Allow"
    actions = ["s3:GetObject"]
    resources = [
      "${aws_s3_bucket.run.arn}/spark-events",
      "${aws_s3_bucket.run.arn}/spark-events_$folder$",
      "${aws_s3_bucket.run.arn}/output",
      "${aws_s3_bucket.run.arn}/work",
    ]
  }
}

resource "aws_iam_role_policy" "emr_instance_s3" {
  name   = "run-bucket-access"
  role   = aws_iam_role.emr_instance.id
  policy = data.aws_iam_policy_document.emr_instance_s3.json
}

resource "aws_iam_instance_profile" "emr_instance" {
  name_prefix = "scholarchain-emr-ec2-"
  role        = aws_iam_role.emr_instance.name
}

# ---------------------------------------------------------------------------------------------
# EMR cleanup service-linked role
# ---------------------------------------------------------------------------------------------
#
# Chosen: created here, explicitly. Reasons: (1) the role is then visible in the reviewed plan
# instead of being created implicitly by the service at first RunJobFlow; (2) the I1 read-only
# check found that it does not exist yet; (3) `terraform destroy` of `base` after the phase removes
# it, so nothing is left behind. If it already exists, set
# var.create_emr_cleanup_service_linked_role = false.
resource "aws_iam_service_linked_role" "emr_cleanup" {
  count            = var.create_emr_cleanup_service_linked_role ? 1 : 0
  aws_service_name = "elasticmapreduce.amazonaws.com"
  description      = "EMR cleanup service-linked role (ScholarChain)"
}
