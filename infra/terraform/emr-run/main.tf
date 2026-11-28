# One bounded EMR on EC2 run of ONE pipeline stage (work order I12-2 item 5; H12-A13):
#
# - stage = "graph" (default, Phase 6): scholarchain.spark.GraphRun through spark-submit. With the
#   Phase 6 inputs (run.auto.tfvars of e301) and the new variables at their defaults, the cluster,
#   step, sizing and configuration are those of Phase 6; the only difference is the explicit
#   `Hadoop` entry in `applications` (README section 14.4).
# - stage = "hadoop" (AG-09): the Hadoop MapReduce pipeline, scholarchain.hadoop.pipeline.HadoopDriver
#   through `hadoop jar` (HADOOP.md "Job graph"; driver options --config, --input (repeatable),
#   --run-id, --started-at, --code-version).
#
# Bounds (decision register Phase 6 round 2, H12-A13): 1 primary + core m5.xlarge on-demand (no
# Spot: no failure handling is implemented); every step is wrapped in `timeout --kill-after=<=120
# <=2700` and fails the cluster on any non-zero exit (TERMINATE_CLUSTER); the cluster ends when it
# has no more steps (keep_job_flow_alive_when_no_steps = false), with a 15-minute idle
# auto-termination as a second stop. Optional managed scaling (default off) lets the core group
# grow from core_instance_count to managed_scaling_max_units and shrink back (Phase 15). Cost
# table: infra/terraform/README.md sections 2 and 14.4.
#
# Entity resolution (ResolveRun) is not an EMR stage: it reads and writes the local file system
# through java.nio (modules/entity-resolution ResolveRun), so the human runs it locally between
# the hadoop and graph stages (README section 14.6).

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
  is_graph      = var.stage == "graph"

  # Hadoop is listed explicitly for the hadoop jar step; EMR installs Hadoop (YARN, HDFS) on every
  # cluster anyway, and Spark on YARN needs it [U, from general knowledge of EMR releases].
  applications = ["Hadoop", "Spark"]

  run_id_for_label = local.is_graph ? var.graph_run_id : var.hadoop_run_id
  run_label        = replace(coalesce(local.run_id_for_label, "run1:unset"), "run1:", "run-")

  # --- graph stage (Phase 6, unchanged) ------------------------------------------------------

  # GraphRun roots are s3a:// (GraphRun layouts; CuratedLayout.validateRoot rejects a trailing
  # slash). The jar is fetched by spark-submit through EMRFS (s3://).
  curated_root = "s3a://${local.bucket}/${var.hadoop_input_prefix}"
  er_root      = "s3a://${local.bucket}/${var.er_input_prefix}"
  graph_root   = "s3a://${local.bucket}/${var.graph_output_prefix}"
  config_uri   = "s3a://${local.bucket}/${var.config_key}"
  jar_uri      = "s3://${local.bucket}/${var.jar_key}"

  # spark.eventLog.dir must be an existing directory when the SparkContext starts (review R-I2
  # F1). `base` creates the zero-byte folder marker; data.aws_s3_object.spark_events_marker below
  # makes the plan fail if it is missing (for example after the bucket was emptied).
  spark_events_key = local.base.spark_events_marker_key

  graphrun_args = concat(
    [
      "--curated-root", local.curated_root,
      "--hadoop-run", coalesce(var.hadoop_run_id, "unset"),
      "--er-root", local.er_root,
      "--er-run", coalesce(var.er_run_id, "unset"),
      "--graph-root", local.graph_root,
      "--graph-run", coalesce(var.graph_run_id, "unset"),
      "--started-at", var.started_at,
      "--config", local.config_uri,
    ],
    var.graphrun_master == "" ? [] : ["--master", var.graphrun_master],
  )

  # GNU coreutils timeout: SIGTERM after step_timeout_seconds, then SIGKILL after
  # step_kill_after_seconds more if the process ignored SIGTERM (for example a driver hanging in
  # shutdown hooks). Worst-case step time: 2700 + 120 = 2,820 s (review R-I2 F2).
  graph_step_args = concat(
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

  graph_steps = [
    {
      name = "graphrun-${local.run_label}"
      args = local.graph_step_args
    },
  ]

  # --- hadoop stage (AG-09) ------------------------------------------------------------------
  #
  # HadoopDriver reads --config with java.nio Paths.get (a local file, not a URI; HadoopDriver.scala),
  # and `hadoop jar` needs a local jar, so two bounded steps first copy the jar and the
  # configuration from the run bucket to the primary node's /tmp through EMRFS
  # (`hadoop fs -copyToLocal`; steps run on the primary node), a third checks the jar's SHA-256
  # against jar_sha256, and the fourth runs the driver. The input files and the output root are
  # URIs (HADOOP.md "Paths": JobSupport.path, new Path(new URI(s))), so they are read and written
  # through S3A directly. The output root is the configuration's `scholarchain.hadoop.output-root`;
  # it must be s3a://<bucket>/output/... (the instance role writes only output/*, work/*,
  # emr-logs/* and spark-events/*), which Terraform cannot read from the file (README 14.4).
  hadoop_local_jar    = "/tmp/scholarchain-hadoop-${local.run_label}.jar"
  hadoop_local_config = "/tmp/scholarchain-hadoop-${local.run_label}.conf"

  hadoop_input_args = flatten([
    for i in var.hadoop_inputs : ["--input", "${i.source}:${i.snapshot}:s3a://${local.bucket}/${i.key}"]
  ])

  hadoop_driver_args = concat(
    [
      "timeout", "--kill-after=${var.step_kill_after_seconds}", tostring(var.step_timeout_seconds),
      "hadoop", "jar", local.hadoop_local_jar,
      "scholarchain.hadoop.pipeline.HadoopDriver",
      "--config", local.hadoop_local_config,
    ],
    local.hadoop_input_args,
    [
      "--run-id", coalesce(var.hadoop_run_id, "unset"),
      "--started-at", var.started_at,
      "--code-version", coalesce(var.hadoop_code_version, "unset"),
    ],
  )

  hadoop_steps = [
    {
      name = "fetch-hadoop-jar-${local.run_label}"
      args = ["timeout", "--kill-after=30", tostring(var.fetch_timeout_seconds), "hadoop", "fs", "-copyToLocal", "s3://${local.bucket}/${var.jar_key}", local.hadoop_local_jar]
    },
    {
      name = "fetch-hadoop-config-${local.run_label}"
      args = ["timeout", "--kill-after=30", tostring(var.fetch_timeout_seconds), "hadoop", "fs", "-copyToLocal", "s3://${local.bucket}/${var.config_key}", local.hadoop_local_config]
    },
    {
      # The two values are positional parameters ($0, $1), never part of the script text.
      name = "verify-hadoop-jar-${local.run_label}"
      args = ["timeout", "--kill-after=10", "120", "bash", "-c", "printf '%s  %s\\n' \"$0\" \"$1\" | sha256sum --check --strict -", var.jar_sha256, local.hadoop_local_jar]
    },
    {
      name = "hadoop-${local.run_label}"
      args = local.hadoop_driver_args
    },
  ]

  steps = local.is_graph ? local.graph_steps : local.hadoop_steps

  # The command each stage's main (last) step must run after its timeout wrapper.
  main_step_args = local.steps[length(local.steps) - 1].args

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
  # The hadoop stage uses the EMR MapReduce defaults (no mapred-site classification); the Spark
  # settings are inert there.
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

  graph_tags = {
    "for-use-with-amazon-emr-managed-policies" = "true"
    "scholarchain:graph-run"                   = coalesce(var.graph_run_id, "unset")
    "scholarchain:hadoop-run"                  = coalesce(var.hadoop_run_id, "unset")
    "scholarchain:er-run"                      = coalesce(var.er_run_id, "unset")
    "scholarchain:started-at"                  = var.started_at
    "scholarchain:jar-key"                     = var.jar_key
    "scholarchain:jar-sha256"                  = var.jar_sha256
    "scholarchain:config-key"                  = var.config_key
  }

  hadoop_tags = {
    "for-use-with-amazon-emr-managed-policies" = "true"
    "scholarchain:stage"                       = "hadoop"
    "scholarchain:hadoop-run"                  = coalesce(var.hadoop_run_id, "unset")
    "scholarchain:started-at"                  = var.started_at
    "scholarchain:jar-key"                     = var.jar_key
    "scholarchain:jar-sha256"                  = var.jar_sha256
    "scholarchain:config-key"                  = var.config_key
    "scholarchain:code-version"                = coalesce(var.hadoop_code_version, "unset")
    "scholarchain:input-count"                 = tostring(length(var.hadoop_inputs))
  }
}

# Read-only check at plan time (a HeadObject with the human's plan credentials): the plan fails
# with a not-found error when the spark-events/ marker is missing. It is restored by a reviewed
# plan of the `base` root, which re-creates aws_s3_object.spark_events_marker.
data "aws_s3_object" "spark_events_marker" {
  bucket = local.bucket
  key    = local.spark_events_key
}

# The resource keeps its Phase 6 address (`graph_run`) for either stage; its state is empty
# between runs, so a rename would gain nothing.
resource "aws_emr_cluster" "graph_run" {
  name          = "scholarchain-${var.stage}-${local.run_label}"
  release_label = local.release_label
  applications  = local.applications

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
    instance_count = var.core_instance_count
  }

  configurations_json = jsonencode(local.configurations)

  dynamic "step" {
    for_each = local.steps

    content {
      name              = step.value.name
      action_on_failure = "TERMINATE_CLUSTER"

      hadoop_jar_step {
        jar  = "command-runner.jar"
        args = step.value.args
      }
    }
  }

  tags = local.is_graph ? local.graph_tags : local.hadoop_tags

  lifecycle {
    # Every change replaces the cluster (a new run). Refuse a plan that would launch a cluster
    # whose steps are not all bounded, or whose main step is not the stage's command.
    precondition {
      condition = alltrue([
        for s in local.steps : (
          s.args[0] == "timeout"
          && can(regex("^--kill-after=[0-9]+$", s.args[1]))
          && tonumber(trimprefix(s.args[1], "--kill-after=")) >= 1
          && tonumber(trimprefix(s.args[1], "--kill-after=")) <= 120
          && can(regex("^[0-9]+$", s.args[2]))
          && tonumber(s.args[2]) <= 2700
        )
      ])
      error_message = "Every step must be wrapped in: timeout --kill-after=<1..120> <seconds <= 2700> ... (worst case 2,820 s per step)."
    }

    precondition {
      condition = local.is_graph ? (
        local.main_step_args[3] == "spark-submit"
        ) : (
        local.main_step_args[3] == "hadoop" && local.main_step_args[4] == "jar"
        && local.main_step_args[6] == "scholarchain.hadoop.pipeline.HadoopDriver"
      )
      error_message = "The main step must run spark-submit (stage graph) or hadoop jar ... scholarchain.hadoop.pipeline.HadoopDriver (stage hadoop)."
    }

    precondition {
      condition     = data.aws_s3_object.spark_events_marker.content_length == 0
      error_message = "The spark-events/ folder marker must be the zero-byte object created by the base root."
    }

    precondition {
      condition = local.is_graph ? (
        var.graph_run_id != null && var.hadoop_run_id != null && var.er_run_id != null && length(var.hadoop_inputs) == 0 && var.hadoop_code_version == null
        ) : (
        var.hadoop_run_id != null && length(var.hadoop_inputs) > 0 && var.hadoop_code_version != null && var.graph_run_id == null && var.er_run_id == null
      )
      error_message = "stage graph needs graph_run_id, hadoop_run_id and er_run_id and no hadoop_inputs or hadoop_code_version; stage hadoop needs hadoop_run_id, hadoop_inputs and hadoop_code_version and no graph_run_id or er_run_id."
    }
  }
}

# Bounded managed scaling (H12-A13; off by default so the Phase 6 graph run is unchanged). The
# limits count core and task nodes, not the primary [U: EMR managed scaling documentation, as
# remembered]. Only the core group is used: minimum = the starting core count, maximum =
# managed_scaling_max_units (> minimum, validated), all on-demand (no Spot).
resource "aws_emr_managed_scaling_policy" "run" {
  count = var.managed_scaling_enabled ? 1 : 0

  cluster_id = aws_emr_cluster.graph_run.id

  compute_limits {
    unit_type                       = "Instances"
    minimum_capacity_units          = var.core_instance_count
    maximum_capacity_units          = var.managed_scaling_max_units
    maximum_ondemand_capacity_units = var.managed_scaling_max_units
    maximum_core_capacity_units     = var.managed_scaling_max_units
  }

  lifecycle {
    precondition {
      condition     = var.managed_scaling_max_units > var.core_instance_count
      error_message = "managed_scaling_max_units must be above core_instance_count, so scale-out and scale-in are possible (H12-A13)."
    }
  }
}
