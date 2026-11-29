# Runtime roles of the ECS services (H12-A7, H12-A12).
#
# 1. One shared TASK-EXECUTION role, used by the ECS agent (not by application code) to pull the
#    image from the one ECR repository, write the six service log groups and read the one
#    API-key-hash secret. Shared because all six task definitions use the same image, the same
#    secret and the same log-group naming; it holds no data-store permission.
# 2. One TASK role per service role (six), each with only the data-plane actions that role's code
#    path needs (SERVICES.md section 7; STORAGE.md sections 4, 17.8, 18). Per-role roles instead of
#    one shared task role, because the read APIs (jobs, evidence, graph, explain) need no write and
#    no model access, and a shared role would give every role the writers' grants.
#
# The services' `aws` backend is not wired yet (SWO-1; SERVICES.md section 12), so the action
# lists below follow the storage design and the KeyValueTable port (get, put, update, query,
# batchPut: GetItem, PutItem, UpdateItem, Query; batchPut is used only by the loaders). README
# section 13.9 lists every grant with its source and the [U] items.

data "aws_iam_policy_document" "ecs_tasks_trust" {
  statement {
    effect  = "Allow"
    actions = ["sts:AssumeRole"]

    principals {
      type        = "Service"
      identifiers = ["ecs-tasks.amazonaws.com"]
    }

    # Confused-deputy protection: only ECS acting for this account in us-east-2.
    condition {
      test     = "StringEquals"
      variable = "aws:SourceAccount"
      values   = [local.account_id]
    }

    condition {
      test     = "ArnLike"
      variable = "aws:SourceArn"
      values   = ["arn:${local.partition}:ecs:${local.region}:${local.account_id}:*"]
    }
  }
}

# ---------------------------------------------------------------------------------------------
# Task-execution role
# ---------------------------------------------------------------------------------------------

resource "aws_iam_role" "task_execution" {
  name                 = "${local.name_prefix}-ecs-task-execution"
  description          = "ScholarChain ECS task execution: image pull, service logs, API-key-hash secret"
  assume_role_policy   = data.aws_iam_policy_document.ecs_tasks_trust.json
  max_session_duration = 3600
}

data "aws_iam_policy_document" "task_execution" {
  # GetAuthorizationToken has no resource-level permission; it returns a registry login token and
  # grants no image access by itself (ECR documentation [U]). The only "*" resource in the runtime
  # roles.
  statement {
    sid       = "EcrAuthToken"
    effect    = "Allow"
    actions   = ["ecr:GetAuthorizationToken"]
    resources = ["*"]
  }

  statement {
    sid    = "PullServicesImage"
    effect = "Allow"
    actions = [
      "ecr:BatchCheckLayerAvailability",
      "ecr:GetDownloadUrlForLayer",
      "ecr:BatchGetImage",
    ]
    resources = [local.ecr_repository_arn]
  }

  # awslogs driver with awslogs-create-group unset: the log groups are created by Terraform
  # (I12-2), so no logs:CreateLogGroup.
  statement {
    sid       = "WriteServiceLogs"
    effect    = "Allow"
    actions   = ["logs:CreateLogStream", "logs:PutLogEvents"]
    resources = local.service_log_group_arns
  }

  statement {
    sid       = "ReadApiKeyHashSecret"
    effect    = "Allow"
    actions   = ["secretsmanager:GetSecretValue"]
    resources = [aws_secretsmanager_secret.api_key_hashes.arn]
  }
}

resource "aws_iam_role_policy" "task_execution" {
  name   = "task-execution"
  role   = aws_iam_role.task_execution.id
  policy = data.aws_iam_policy_document.task_execution.json
}

# ---------------------------------------------------------------------------------------------
# Task roles, one per service role
# ---------------------------------------------------------------------------------------------

locals {
  # DynamoDB partition-key prefixes (dynamodb:LeadingKeys, ForAllValues:StringLike). Sources:
  # QuerySession: plans and answers under the request run ID `run1:` (STORAGE.md 4.3), audits
  # `AUDIT#` (17.8), jobs `JOB#`, hints `JOBQ#` (18.2), idempotency `IDEMPOTENCY#` (18.3), traces
  # `TRACE#` (18.5). EvidenceBundle: bundles under the query plan ID `qp1:` (4.4), index items
  # `EVIDENCE#` (18.4).
  qs_all_keys   = ["run1:*", "AUDIT#*", "JOB#*", "JOBQ#*", "IDEMPOTENCY#*", "TRACE#*"]
  eb_all_keys   = ["qp1:*", "EVIDENCE#*"]
  item_rw       = ["dynamodb:GetItem", "dynamodb:PutItem", "dynamodb:UpdateItem", "dynamodb:Query"]
  item_put_read = ["dynamodb:GetItem", "dynamodb:PutItem", "dynamodb:Query"]
  item_read     = ["dynamodb:GetItem", "dynamodb:Query"]

  leading_keys = {
    qs_all      = local.qs_all_keys
    eb_all      = local.eb_all_keys
    qs_jobs     = ["JOB#*", "run1:*"]
    qs_explain  = ["AUDIT#*", "TRACE#*", "run1:*"]
    eb_bundles  = ["qp1:*"]
    eb_evidence = local.eb_all_keys
    none        = []
  }

  # One statement object: sid, actions, resources, and an optional LeadingKeys set (key of
  # local.leading_keys; "none" for no condition) and an optional Neptune language condition.
  #
  # ListRunBucket (H12-E4, O-1 option A): unconditioned s3:ListBucket on the base run bucket ARN
  # only, for query-api, query-worker, jobs-api and evidence-api; graph-api and explain-api get
  # none. Unconditioned so that a missing object returns 404, not 403 (object requests carry no
  # s3:prefix key; same reason as the data loader roles). Trade-off: these roles can list every
  # key name in the run bucket; object contents stay limited to the GetObject prefixes. README
  # section 13.9. Live verification of the 404 behaviour remains required (SWO-4).
  workflow_statements = concat(
    [
      { sid = "QuerySessionReadWrite", actions = local.item_rw, resources = [local.table_arn["query-session"]], keys = "qs_all", cypher = false },
      { sid = "EvidenceBundleReadWrite", actions = local.item_put_read, resources = [local.table_arn["evidence-bundle"]], keys = "eb_all", cypher = false },
      { sid = "ReadCaches", actions = local.item_read, resources = [local.table_arn["entity-link-cache"], local.table_arn["researcher-metric-cache"], local.table_arn["artifact-registry"]], keys = "none", cypher = false },
      { sid = "ListRunBucket", actions = ["s3:ListBucket"], resources = [local.bucket_arn], keys = "none", cypher = false },
      { sid = "ReadStoreObjects", actions = ["s3:GetObject"], resources = [local.semantic_context_objects, local.evidence_bundle_objects, local.graph_objects], keys = "none", cypher = false },
      { sid = "WriteLargeEvidenceBundles", actions = ["s3:PutObject"], resources = [local.evidence_bundle_objects], keys = "none", cypher = false },
      { sid = "QueryProductionIndexes", actions = ["s3vectors:QueryVectors", "s3vectors:GetVectors"], resources = local.index_arns, keys = "none", cypher = false },
    ],
    local.neptune_db_arn == null ? [] : [
      { sid = "NeptuneReadOpenCypher", actions = ["neptune-db:ReadDataViaQuery"], resources = [local.neptune_db_arn], keys = "none", cypher = true },
    ],
    # M5 (Phase 13): generation and query embedding are separate grants. Generation (Bedrock
    # Converse, rag mode = live) needs model_invoke_enabled and the approved ARNs; the Titan V2
    # query embedding (rag semantic stage) needs query_embedding_enabled. The deployed
    # configuration (offline synthesis, semantic disabled) needs neither. Whether Converse is
    # authorized by bedrock:InvokeModel alone is [U] (S13-1 M8); no other Bedrock action is added.
    var.model_invoke_enabled ? [
      { sid = "InvokeApprovedModels", actions = ["bedrock:InvokeModel"], resources = var.generation_model_arns, keys = "none", cypher = false },
    ] : [],
    var.query_embedding_enabled ? [
      { sid = "InvokeQueryEmbeddingModel", actions = ["bedrock:InvokeModel"], resources = [local.embedding_model_arn], keys = "none", cypher = false },
    ] : [],
  )

  task_role_statements = {
    # Runs the workflow synchronously (QueryApi -> RuntimeWorkflow), writes idempotency records
    # and creates jobs.
    "query-api" = local.workflow_statements

    # Runs the workflow for claimed jobs and writes job state, hints, results.
    "query-worker" = local.workflow_statements

    # Jobs.get, QuerySessions.answer, EvidenceBundles.get (SERVICES.md section 7). Read-only.
    "jobs-api" = [
      { sid = "ReadJobsAndAnswers", actions = local.item_read, resources = [local.table_arn["query-session"]], keys = "qs_jobs", cypher = false },
      { sid = "ReadBundles", actions = local.item_read, resources = [local.table_arn["evidence-bundle"]], keys = "eb_bundles", cypher = false },
      { sid = "ListRunBucket", actions = ["s3:ListBucket"], resources = [local.bucket_arn], keys = "none", cypher = false },
      { sid = "ReadLargeEvidenceBundles", actions = ["s3:GetObject"], resources = [local.evidence_bundle_objects], keys = "none", cypher = false },
    ]

    # EvidenceIndex.lookup, EvidenceBundles.get / forQuery. Read-only.
    "evidence-api" = [
      { sid = "ReadEvidence", actions = local.item_read, resources = [local.table_arn["evidence-bundle"]], keys = "eb_evidence", cypher = false },
      { sid = "ListRunBucket", actions = ["s3:ListBucket"], resources = [local.bucket_arn], keys = "none", cypher = false },
      { sid = "ReadLargeEvidenceBundles", actions = ["s3:GetObject"], resources = [local.evidence_bundle_objects], keys = "none", cypher = false },
    ]

    # GraphExploration.node / neighbours (Neptune, read-only openCypher) and the active graph run
    # (ArtifactRegistry, [U] whether graph-api reads it directly; read-only either way).
    "graph-api" = concat(
      [
        { sid = "ReadArtifactRegistry", actions = local.item_read, resources = [local.table_arn["artifact-registry"]], keys = "none", cypher = false },
      ],
      local.neptune_db_arn == null ? [] : [
        { sid = "NeptuneReadOpenCypher", actions = ["neptune-db:ReadDataViaQuery"], resources = [local.neptune_db_arn], keys = "none", cypher = true },
      ],
    )

    # QueryAudits.get, ExecutionTraces.get, QuerySessions.answer. Read-only.
    "explain-api" = [
      { sid = "ReadAuditsTracesAnswers", actions = local.item_read, resources = [local.table_arn["query-session"]], keys = "qs_explain", cypher = false },
    ]
  }
}

check "model_arns_when_enabled" {
  assert {
    condition     = !var.model_invoke_enabled || length(var.generation_model_arns) > 0
    error_message = "model_invoke_enabled = true needs the approved model ARNs in generation_model_arns."
  }
}

resource "aws_iam_role" "task" {
  for_each = local.service_roles

  name                 = "${local.name_prefix}-task-${each.key}"
  description          = "ScholarChain ${each.key} task role (runtime data plane only)"
  assume_role_policy   = data.aws_iam_policy_document.ecs_tasks_trust.json
  max_session_duration = 3600

  tags = {
    "service-role" = each.key
  }
}

data "aws_iam_policy_document" "task" {
  for_each = local.service_roles

  dynamic "statement" {
    for_each = local.task_role_statements[each.key]

    content {
      sid       = statement.value.sid
      effect    = "Allow"
      actions   = statement.value.actions
      resources = statement.value.resources

      dynamic "condition" {
        for_each = statement.value.keys == "none" ? [] : [local.leading_keys[statement.value.keys]]

        content {
          test     = "ForAllValues:StringLike"
          variable = "dynamodb:LeadingKeys"
          values   = condition.value
        }
      }

      # Same comparison as neptune-it (the language value strings are [U], STORAGE.md section 14
      # item 7): read queries in openCypher only, never Gremlin or SPARQL.
      dynamic "condition" {
        for_each = statement.value.cypher ? [1] : []

        content {
          test     = "StringEqualsIgnoreCase"
          variable = "neptune-db:QueryLanguage"
          values   = ["opencypher"]
        }
      }
    }
  }
}

resource "aws_iam_role_policy" "task" {
  for_each = local.service_roles

  name   = "runtime-data-plane"
  role   = aws_iam_role.task[each.key].id
  policy = data.aws_iam_policy_document.task[each.key].json

  lifecycle {
    # Hard stop (the check above only warns): since M5 the generation statement lists only
    # generation_model_arns, so an empty list would render a statement without resources.
    precondition {
      condition     = !var.model_invoke_enabled || length(var.generation_model_arns) > 0
      error_message = "model_invoke_enabled = true needs the approved model ARNs in generation_model_arns."
    }
  }
}
