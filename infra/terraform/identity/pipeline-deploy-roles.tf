# Step Functions role (bounded pipeline) and deployment-execution role.
#
# Reused, not duplicated (H12-A1, I12-1 item 3): the EMR service role, EMR instance role and
# instance profile from `base` (outputs passed through in outputs.tf), and the storage loader
# roles from `storage-it`. No new EMR or loader role is created here.

# ---------------------------------------------------------------------------------------------
# Step Functions role
# ---------------------------------------------------------------------------------------------
#
# Scope: a WATCH-ONLY state machine (workflow/states.tf uses only the AWS SDK integration
# `aws-sdk:emr:describeStep`). The role may describe steps on an EXISTING, project-tagged EMR
# cluster and deliver the state machine's logs, nothing else. It cannot add, cancel or launch
# steps, and it cannot create, resize or terminate a cluster (capacity stays with the reviewed
# Terraform of the EMR root, H12-A13); it cannot pass any role. No `.sync` integration is used, so
# no managed EventBridge rule permission is granted (I12-4 items 7-8, H12-E3). A state machine
# that launches steps or clusters (HD-11) would be a reviewed change to this policy. Action names
# are from the Step Functions and EMR IAM documentation, [U] not re-read in this session.

data "aws_iam_policy_document" "states_trust" {
  statement {
    effect  = "Allow"
    actions = ["sts:AssumeRole"]

    principals {
      type        = "Service"
      identifiers = ["states.amazonaws.com"]
    }

    condition {
      test     = "StringEquals"
      variable = "aws:SourceAccount"
      values   = [local.account_id]
    }

    condition {
      test     = "ArnLike"
      variable = "aws:SourceArn"
      values   = [local.state_machine_arn]
    }
  }
}

resource "aws_iam_role" "step_functions" {
  name                 = "${local.name_prefix}-states-pipeline"
  description          = "ScholarChain bounded pipeline state machine: EMR steps on tagged clusters, logs"
  assume_role_policy   = data.aws_iam_policy_document.states_trust.json
  max_session_duration = 3600
}

data "aws_iam_policy_document" "step_functions" {
  statement {
    sid       = "DescribeStepsOnProjectClusters"
    effect    = "Allow"
    actions   = ["elasticmapreduce:DescribeStep"]
    resources = ["arn:${local.partition}:elasticmapreduce:${local.region}:${local.account_id}:cluster/*"]

    condition {
      test     = "StringEquals"
      variable = "aws:ResourceTag/project"
      values   = ["scholarchain"]
    }
  }

  # CloudWatch Logs delivery for Step Functions logging. These log-delivery actions do not
  # support resource-level permissions (Step Functions logging documentation [U]), so "*" is
  # required; they configure delivery only and read no log data.
  statement {
    sid    = "StateMachineLogDelivery"
    effect = "Allow"
    actions = [
      "logs:CreateLogDelivery",
      "logs:GetLogDelivery",
      "logs:UpdateLogDelivery",
      "logs:DeleteLogDelivery",
      "logs:ListLogDeliveries",
      "logs:PutResourcePolicy",
      "logs:DescribeResourcePolicies",
      "logs:DescribeLogGroups",
    ]
    resources = ["*"]
  }
}

resource "aws_iam_role_policy" "step_functions" {
  name   = "bounded-pipeline"
  role   = aws_iam_role.step_functions.id
  policy = data.aws_iam_policy_document.step_functions.json
}

# ---------------------------------------------------------------------------------------------
# Deployment-execution role
# ---------------------------------------------------------------------------------------------
#
# Used by deploy.sh and rollback.sh (I12-3) under a human-assumed session: push the services
# image to the one repository (immutable Git SHA tags, H12-A12), point the six ECS services at a
# task-definition revision that the human registered through a reviewed Terraform apply, and read
# back what was deployed (services, tasks, task definitions, image scan findings, service logs,
# the repository URI and the interface endpoints' state). Separate from runtime (H12-A7): no
# data-store, secret-value, model or IAM permission, and no ecs:RegisterTaskDefinition (so no
# iam:PassRole is needed or granted), ecs:TagResource or ecs:ListTagsForResource: registration
# stays Terraform-managed (HD-16, decided H12-E3; README section 15.3).
#
# Residual: ecs:UpdateService can also change desiredCount; IAM has no condition key for it. The
# capacity guard rails are therefore the scripts and the human approval (README section 13.10).

data "aws_iam_policy_document" "deployment_trust" {
  statement {
    effect  = "Allow"
    actions = ["sts:AssumeRole"]

    principals {
      type        = "AWS"
      identifiers = var.trusted_principal_arns
    }
  }
}

resource "aws_iam_role" "deployment" {
  name                 = "${local.name_prefix}-deployment"
  description          = "ScholarChain deployment execution: ECR push, ECS update-service, describe (no runtime data access)"
  assume_role_policy   = data.aws_iam_policy_document.deployment_trust.json
  max_session_duration = var.deployment_role_max_session_seconds
}

data "aws_iam_policy_document" "deployment" {
  statement {
    sid       = "EcrAuthToken"
    effect    = "Allow"
    actions   = ["ecr:GetAuthorizationToken"]
    resources = ["*"]
  }

  statement {
    sid    = "PushAndInspectServicesImage"
    effect = "Allow"
    actions = [
      "ecr:BatchCheckLayerAvailability",
      "ecr:InitiateLayerUpload",
      "ecr:UploadLayerPart",
      "ecr:CompleteLayerUpload",
      "ecr:PutImage",
      "ecr:BatchGetImage",
      "ecr:GetDownloadUrlForLayer",
      "ecr:DescribeImages",
      "ecr:ListImages",
      "ecr:DescribeImageScanFindings",
      # deploy.sh and rollback.sh read the repository URI (aws-context; review R-P12-1 M1).
      "ecr:DescribeRepositories",
    ]
    resources = [local.ecr_repository_arn]
  }

  # deploy.sh prerequisite-endpoints checks that the interface endpoints are available (review
  # R-P12-1 M1). ec2:DescribeVpcEndpoints has no resource-level permission (EC2 documentation
  # [U]), so "*" is required; it is read-only and returns endpoint metadata only.
  statement {
    sid       = "DescribeVpcEndpointsReadOnly"
    effect    = "Allow"
    actions   = ["ec2:DescribeVpcEndpoints"]
    resources = ["*"]
  }

  statement {
    sid       = "UpdateAndDescribeServices"
    effect    = "Allow"
    actions   = ["ecs:UpdateService", "ecs:DescribeServices"]
    resources = local.ecs_service_arns
  }

  statement {
    sid       = "DescribeCluster"
    effect    = "Allow"
    actions   = ["ecs:DescribeClusters"]
    resources = [local.ecs_cluster_arn]
  }

  statement {
    sid       = "ListTasksInCluster"
    effect    = "Allow"
    actions   = ["ecs:ListTasks"]
    resources = ["*"]

    condition {
      test     = "ArnEquals"
      variable = "ecs:cluster"
      values   = [local.ecs_cluster_arn]
    }
  }

  statement {
    sid       = "DescribeTasksInCluster"
    effect    = "Allow"
    actions   = ["ecs:DescribeTasks"]
    resources = [local.ecs_task_arns]
  }

  # DescribeTaskDefinition does not support resource-level permissions (ECS documentation [U]).
  # Read-only.
  statement {
    sid       = "DescribeTaskDefinitions"
    effect    = "Allow"
    actions   = ["ecs:DescribeTaskDefinition"]
    resources = ["*"]
  }

  statement {
    sid       = "ReadServiceLogsForEvidence"
    effect    = "Allow"
    actions   = ["logs:FilterLogEvents", "logs:GetLogEvents"]
    resources = local.service_log_group_arns
  }
}

resource "aws_iam_role_policy" "deployment" {
  name   = "deployment-execution"
  role   = aws_iam_role.deployment.id
  policy = data.aws_iam_policy_document.deployment.json
}
