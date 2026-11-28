# Bounded-pipeline state machine (README section 14.6).
#
# Input (written by run-bounded-pipeline.sh, I12-3, after the human's launch of `emr-run`):
#   {"stage": "hadoop" | "graph", "clusterId": "j-...", "stepId": "s-..."}
# where stepId is the stage's MAIN (last) step (`aws emr list-steps`). The steps run in order and
# every one has ActionOnFailure TERMINATE_CLUSTER, so the main step is COMPLETED only if every
# earlier step completed, and an earlier failure leaves it CANCELLED.
#
# The only AWS call is elasticmapreduce:DescribeStep through the AWS SDK service integration
# (`aws-sdk:emr:describeStep` [U]: integration name and error names from the Step Functions
# documentation as remembered). The identity Step Functions role grants only
# elasticmapreduce:DescribeStep, on project-tagged clusters, plus the log-delivery actions
# (I12-4 applied in IR12-3: AddJobFlowSteps, CancelSteps and the .sync managed rule were removed).

locals {
  terminal_failure_states = ["CANCEL_PENDING", "CANCELLED", "FAILED", "INTERRUPTED"]

  definition = {
    Comment        = "ScholarChain bounded pipeline: watch one EMR stage run, then name the next human-run stage. Creates, resizes and terminates nothing."
    StartAt        = "ValidateInput"
    TimeoutSeconds = var.max_execution_seconds
    States = {
      ValidateInput = {
        Type = "Choice"
        Choices = [
          {
            And = [
              { Variable = "$.stage", IsPresent = true },
              { Variable = "$.clusterId", IsPresent = true },
              { Variable = "$.stepId", IsPresent = true },
              { Variable = "$.clusterId", StringMatches = "j-*" },
              { Variable = "$.stepId", StringMatches = "s-*" },
              {
                Or = [
                  { Variable = "$.stage", StringEquals = "hadoop" },
                  { Variable = "$.stage", StringEquals = "graph" },
                ]
              },
            ]
            Next = "DescribeMainStep"
          },
        ]
        Default = "InvalidInput"
      }

      InvalidInput = {
        Type  = "Fail"
        Error = "ScholarChain.InvalidInput"
        Cause = "Input must be {stage: hadoop|graph, clusterId: j-..., stepId: s-...}."
      }

      DescribeMainStep = {
        Type     = "Task"
        Resource = "arn:aws:states:::aws-sdk:emr:describeStep"
        Parameters = {
          "ClusterId.$" = "$.clusterId"
          "StepId.$"    = "$.stepId"
        }
        ResultSelector = {
          "state.$" = "$.Step.Status.State"
          "name.$"  = "$.Step.Name"
        }
        ResultPath = "$.step"
        Retry = [
          {
            ErrorEquals     = ["States.TaskFailed"]
            IntervalSeconds = 10
            MaxAttempts     = 3
            BackoffRate     = 2
          },
        ]
        Catch = [
          {
            ErrorEquals = ["States.ALL"]
            ResultPath  = "$.error"
            Next        = "DescribeFailed"
          },
        ]
        Next = "StepState"
      }

      DescribeFailed = {
        Type  = "Fail"
        Error = "ScholarChain.DescribeStepFailed"
        Cause = "DescribeStep failed after retries (wrong IDs, missing permission, or a cluster without the project tag)."
      }

      StepState = {
        Type = "Choice"
        Choices = concat(
          [
            { Variable = "$.step.state", StringEquals = "COMPLETED", Next = "NextStage" },
          ],
          [for s in local.terminal_failure_states : { Variable = "$.step.state", StringEquals = s, Next = "StageFailed" }],
        )
        Default = "WaitBeforePoll"
      }

      WaitBeforePoll = {
        Type    = "Wait"
        Seconds = var.poll_seconds
        Next    = "DescribeMainStep"
      }

      StageFailed = {
        Type  = "Fail"
        Error = "ScholarChain.StageFailed"
        Cause = "The stage's main step ended CANCELLED, FAILED or INTERRUPTED; the cluster terminates itself (TERMINATE_CLUSTER). See scripts/emr-run-status.sh and the step logs under emr-logs/."
      }

      NextStage = {
        Type = "Choice"
        Choices = [
          { Variable = "$.stage", StringEquals = "hadoop", Next = "EntityResolutionIsHumanRun" },
        ]
        Default = "StorageLoadIsHumanRun"
      }

      EntityResolutionIsHumanRun = {
        Type = "Pass"
        Result = {
          completedStage = "hadoop"
          nextStage      = "entity-resolution"
          automated      = false
          note           = "ResolveRun reads and writes the local file system (java.nio); the human fetches the curated output, runs it, uploads the ER root under input/er, then launches emr-run with stage graph."
        }
        ResultPath = "$.next"
        Next       = "Done"
      }

      StorageLoadIsHumanRun = {
        Type = "Pass"
        Result = {
          completedStage = "graph"
          nextStage      = "storage-load"
          automated      = false
          note           = "StorageLoadMain is human-run with the data loader role; the Neptune part also needs the in-VPC client (README section 14.5, not implemented)."
        }
        ResultPath = "$.next"
        Next       = "Done"
      }

      Done = {
        Type = "Succeed"
      }
    }
  }
}

resource "aws_cloudwatch_log_group" "states" {
  name              = module.naming.state_machine_log_group_name
  retention_in_days = var.log_retention_days
}

resource "aws_sfn_state_machine" "pipeline" {
  name     = module.naming.state_machine_name
  role_arn = local.states_role_arn
  type     = "STANDARD"

  definition = jsonencode(local.definition)

  # The execution data is the input above and DescribeStep results: IDs and states only, no secret.
  logging_configuration {
    log_destination        = "${aws_cloudwatch_log_group.states.arn}:*"
    include_execution_data = true
    level                  = "ALL"
  }

  tracing_configuration {
    enabled = false
  }
}
