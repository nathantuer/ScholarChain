# One bounded EMR on EC2 run of scholarchain.spark.GraphRun.
#
# Bounds (decision register, round 2): 1 primary + 1 core m5.xlarge on-demand; the step is wrapped
# in `timeout --kill-after=120 2700` (SIGTERM at 45 minutes, SIGKILL 120 s later if spark-submit
# is still alive, so the step ends within 2,820 s) and fails the cluster on any non-zero exit
# (TERMINATE_CLUSTER);
# the cluster ends when it has no more steps (keep_job_flow_alive_when_no_steps = false), with a
# 15-minute idle auto-termination as a second stop. Cost table: infra/terraform/README.md.

data "terraform_remote_state" "base" {
  backend = "local"

  config = {
    path = var.base_state_path
  }
}

locals {
  base   = data.terraform_remote_state.base.outputs
  bucket = local.base.bucket_name

  release_label = "emr-spark-8.2.0" # Spark 4.1.3, Scala 2.13.17, Hadoop 3.4.2, Java 17 default
  instance_type = "m5.xlarge"

  # GraphRun roots are s3a:// (GraphRun layouts; CuratedLayout.validateRoot rejects a trailing
  # slash). The jar is fetched by spark-submit through EMRFS (s3://).
  curated_root = "s3a://${local.bucket}/${var.hadoop_input_prefix}"
  er_root      = "s3a://${local.bucket}/${var.er_input_prefix}"
  graph_root   = "s3a://${local.bucket}/${var.graph_output_prefix}"
  config_uri   = "s3a://${local.bucket}/${var.config_key}"
  jar_uri      = "s3://${local.bucket}/${var.jar_key}"

  graph_run_label = replace(var.graph_run_id, "run1:", "run-")

  # spark.eventLog.dir must be an existing directory when the SparkContext starts (review R-I2
  # F1). `base` creates the zero-byte folder marker; data.aws_s3_object.spark_events_marker below
  # makes the plan fail if it is missing (for example after the bucket was emptied).
  spark_events_key = local.base.spark_events_marker_key

  graphrun_args = concat(
    [
      "--curated-root", local.curated_root,
      "--hadoop-run", var.hadoop_run_id,
      "--er-root", local.er_root,
      "--er-run", var.er_run_id,
      "--graph-root", local.graph_root,
      "--graph-run", var.graph_run_id,
      "--started-at", var.started_at,
      "--config", local.config_uri,
    ],
    var.graphrun_master == "" ? [] : ["--master", var.graphrun_master],
  )

  # GNU coreutils timeout: SIGTERM after step_timeout_seconds, then SIGKILL after
  # step_kill_after_seconds more if the process ignored SIGTERM (for example a driver hanging in
  # shutdown hooks). Worst-case step time: 2700 + 120 = 2,820 s (review R-I2 F2).
  step_args = concat(
    [
      "timeout", "--kill-after=${var.step_kill_after_seconds}", tostring(var.step_timeout_seconds),
      "spark-submit",
      "--master", "yarn",
      "--deploy-mode", "client",
      "--class", "scholarchain.spark.GraphRun",
      local.jar_uri,
    ],
    local.graphrun_args,
  )

  # Spark sizing for ONE m5.xlarge core node (4 vCPU, 16 GiB; YARN NodeManager memory 12288 MiB
  # and 4 vCores, the EMR defaults for m5.xlarge, from the EMR task-configuration table):
  #   1 executor x (8g heap + 1g overhead) = 9216 MiB, 3 cores;
  #   client-mode YARN application master: 512m + 384m overhead = 896 MiB, 1 core
  #   (spark.yarn.am.cores, set explicitly);
  #   total 10112 MiB <= 12288 MiB and 4 vCores <= 4 vCores (review R-I2 F7).
  # Scheduler assumption: the containers fit whether the Capacity Scheduler counts memory only
  # (DefaultResourceCalculator) or memory and vCores (DominantResourceCalculator), so the sizing
  # does not depend on which one emr-spark-8.2.0 configures (not re-read for this release).
  # The driver runs on the primary node (client mode), outside YARN, with a 4g heap (the primary
  # has 16 GiB).
  # Dynamic allocation is off, so the executor count is fixed and the run is reproducible.
  # Java: emr-spark-8.2.0 defaults to Java 17, so no JAVA_HOME override is set.
  #
  # core-site applies to every Hadoop Configuration on the nodes, including the plain
  # `new Configuration()` that GraphRun.main builds for --config and input discovery before any
  # SparkSession exists. GraphRun.launchConfiguration also copies every spark.hadoop.<key>
  # setting passed to spark-submit onto that object as <key> (modules/spark/SPARK.md section 1.0),
  # so either route reaches it; core-site is used here because it covers every Hadoop client on
  # the nodes, not only the Spark driver.
  configurations = [
    {
      Classification = "spark"
      Properties = {
        maximizeResourceAllocation = "false"
      }
    },
    {
      Classification = "spark-defaults"
      Properties = {
        "spark.dynamicAllocation.enabled" = "false"
        "spark.executor.instances"        = "1"
        "spark.executor.cores"            = "3"
        "spark.executor.memory"           = "8g"
        "spark.executor.memoryOverhead"   = "1g"
        "spark.driver.memory"             = "4g"
        "spark.yarn.am.memory"            = "512m"
        "spark.yarn.am.cores"             = "1"
        "spark.eventLog.enabled"          = "true"
        "spark.eventLog.dir"              = "s3://${local.bucket}/${local.spark_events_key}"
      }
    },
    {
      Classification = "core-site"
      Properties = {
        "fs.s3a.endpoint.region" = "us-east-2"
      }
    },
  ]
}

# Read-only check at plan time (a HeadObject with the human's plan credentials): the plan fails
# with a not-found error when the spark-events/ marker is missing. It is restored by a reviewed
# plan of the `base` root, which re-creates aws_s3_object.spark_events_marker.
data "aws_s3_object" "spark_events_marker" {
  bucket = local.bucket
  key    = local.spark_events_key
}

resource "aws_emr_cluster" "graph_run" {
  name          = "scholarchain-graph-${local.graph_run_label}"
  release_label = local.release_label
  applications  = ["Spark"]

  service_role = local.base.emr_service_role_arn
  log_uri      = "s3://${local.bucket}/emr-logs/"

  termination_protection            = false
  keep_job_flow_alive_when_no_steps = false

  auto_termination_policy {
    idle_timeout = var.idle_timeout_seconds
  }

  ec2_attributes {
    subnet_id                         = local.base.subnet_id
    emr_managed_master_security_group = local.base.emr_primary_security_group_id
    emr_managed_slave_security_group  = local.base.emr_core_security_group_id
    instance_profile                  = local.base.emr_instance_profile_arn
  }

  master_instance_group {
    name           = "primary"
    instance_type  = local.instance_type
    instance_count = 1
  }

  core_instance_group {
    name           = "core"
    instance_type  = local.instance_type
    instance_count = 1
  }

  configurations_json = jsonencode(local.configurations)

  step {
    name              = "graphrun-${local.graph_run_label}"
    action_on_failure = "TERMINATE_CLUSTER"

    hadoop_jar_step {
      jar  = "command-runner.jar"
      args = local.step_args
    }
  }

  tags = {
    "for-use-with-amazon-emr-managed-policies" = "true"
    "scholarchain:graph-run"                   = var.graph_run_id
    "scholarchain:hadoop-run"                  = var.hadoop_run_id
    "scholarchain:er-run"                      = var.er_run_id
    "scholarchain:started-at"                  = var.started_at
    "scholarchain:jar-key"                     = var.jar_key
    "scholarchain:jar-sha256"                  = var.jar_sha256
    "scholarchain:config-key"                  = var.config_key
  }

  lifecycle {
    # Every change replaces the cluster (a new run). Refuse a plan that would launch a cluster
    # whose step args are not the bounded spark-submit.
    precondition {
      condition = (
        local.step_args[0] == "timeout"
        && can(regex("^--kill-after=[0-9]+$", local.step_args[1]))
        && tonumber(trimprefix(local.step_args[1], "--kill-after=")) >= 1
        && tonumber(trimprefix(local.step_args[1], "--kill-after=")) <= 120
        && can(regex("^[0-9]+$", local.step_args[2]))
        && tonumber(local.step_args[2]) <= 2700
        && local.step_args[3] == "spark-submit"
      )
      error_message = "The step must be wrapped in: timeout --kill-after=<1..120> <seconds <= 2700> spark-submit ... (worst case 2,820 s)."
    }

    precondition {
      condition     = data.aws_s3_object.spark_events_marker.content_length == 0
      error_message = "The spark-events/ folder marker must be the zero-byte object created by the base root."
    }
  }
}
