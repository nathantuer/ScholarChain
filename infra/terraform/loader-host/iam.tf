# Instance role and profile (IN14-4). The ONLY permission is the AWS managed policy
# AmazonSSMManagedInstanceCore (SSM agent registration and Session Manager channels). No inline
# policy, no other attachment: the instance never reads S3, DynamoDB, Neptune data or any secret.
# Every data-plane call of the load is made from the laptop with the human's temporary loader
# credentials, through the port forward (README section 14.5, option D).
#
# Residual (reported, README section 14.5): AmazonSSMManagedInstanceCore also allows
# ssm:GetParameter(s) on every parameter of the account [U: managed policy content, not re-read];
# the project keeps no secret in Parameter Store (secrets are in Secrets Manager, by ARN).
#
# force_detach_policies = true: at teardown the role is deleted even if a policy was attached
# outside Terraform (drift), so the destroy plan cannot stop on a DeleteConflict.

data "aws_iam_policy_document" "loader_host_trust" {
  statement {
    sid     = "Ec2AssumesForSessionManager"
    effect  = "Allow"
    actions = ["sts:AssumeRole"]

    principals {
      type        = "Service"
      identifiers = ["ec2.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "loader_host" {
  name                  = local.host_name
  description           = "ScholarChain SSM-only Neptune loader host (IN14-4); AmazonSSMManagedInstanceCore only"
  assume_role_policy    = data.aws_iam_policy_document.loader_host_trust.json
  max_session_duration  = 3600
  force_detach_policies = true
}

resource "aws_iam_role_policy_attachment" "loader_host_ssm_core" {
  role       = aws_iam_role.loader_host.name
  policy_arn = "arn:${local.partition}:iam::aws:policy/AmazonSSMManagedInstanceCore"
}

resource "aws_iam_instance_profile" "loader_host" {
  name = local.host_name
  role = aws_iam_role.loader_host.name
}
