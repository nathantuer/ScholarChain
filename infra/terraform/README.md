# ScholarChain infrastructure: bounded EMR run of the Spark graph stage (Phase 6)

Sections 1-8 cover the Phase 6 roots `base` and `emr-run`. Sections 9 and 10 cover the Phase 7
storage integration roots `storage-it` and `neptune-it` (work order I7): Terraform source only,
formatted and validated, **never planned, applied or deployed by an agent**. Section 11 covers
the Phase 8 additions to `storage-it` (work order I8-1, human decision H8-5): the same status.
Sections 12 and 13 cover the Phase 12 roots `foundation`, `network` and `identity` and the
shared module `modules/naming` (work order I12-1): the same status. Section 14 covers the Phase 12
roots `data`, `neptune`, `runtime`, `workflow` and `observability`, the `emr-run` extension
(stage `hadoop`, managed scaling) and the additive `base` lifecycle option (work order I12-2): the
same status. Section 15 covers the six Phase 12 operational scripts under `scripts/` (work
order I12-3): authored and syntax-checked offline, **never run against AWS or Terraform by an
agent**. Companion documents: `PLANNING.md` (plan order for unapplied roots) and
`REMOTE-STATE.md` (remote-state design, not implemented).

### Roots at a glance (Phase 12)

| Root | Status | Reads | Billable by default |
|---|---|---|---|
| `base` | **live** (applied in Phase 6, local state); I12-2 adds one gated lifecycle option whose default changes nothing (section 14.1) | — | no hourly charge (bucket storage only) |
| `emr-run` | state empty (cluster terminated); I12-2 adds stage `hadoop` and optional managed scaling, Phase 6 graph defaults kept (section 14.4) | `base` | no (exists only per run) |
| `storage-it` | never planned or applied; Phase 12 adds two tags | `base` | no |
| `neptune-it` | never planned or applied; Phase 12 adds two tags | `base`, `storage-it` | no (`neptune_enabled = false`) |
| `foundation` | new, never planned or applied | — | no (budget off) |
| `network` | new, never planned or applied | `base` | no (interface endpoints and ingress off) |
| `identity` | new, never planned or applied | `base` | the secret, once it exists ([U] price) |
| `data` | new (I12-2), never planned or applied | `base` | no (on-demand tables, empty indexes; storage only) |
| `neptune` | new (I12-2), never planned or applied | `base`, `network`, `data` | no (`neptune_enabled = false`) |
| `runtime` | new (I12-2), never planned or applied; Phase 13 adds the task store environment and `skip_destroy` (section 17) | `network`, `identity`, `base`, `neptune` | no (desired counts 0; ECR storage only) |
| `workflow` | new (I12-2), never planned or applied | `identity` | no (per transition and request only) |
| `observability` | new (I12-2), never planned or applied | `network` | no (dashboard and alarms off) |
| `loader-host` | new (Phase 14, IN14-4), never planned or applied; one window only (section 14.5, option D) | `network` | **yes while it exists** (one t4g.micro; it terminates itself 2 h after boot) |

Order: `base` → (`foundation`, `network`, `identity`, `storage-it`, `data`) → (`neptune-it`,
`neptune`, `workflow`, `observability`) → `runtime` (it also reads `neptune` since Phase 13)
(`PLANNING.md` sections 1 and 3). Phase 14 (IN14-4): `loader-host` reads only `network` and is
planned after `network` is applied with `loader_host_enabled` (section 14.5, option D). Phase 13 changes (work order I13-1) are in section 17; the
Phases 14-16 cost estimates are in `COSTS.md`. The Phase 12 signed plans of `identity` and `data`
predate the Phase 13 code and are stale: both roots need a new reviewed plan (section 17.6).

Owner: infra-engineer. Authority: decision register, Phase 6 round 2 ("EMR preparation authorized
(authoring only)", "EMR path"); background `docs/agent-runs/phase-06/report-I1-infra-engineer.md`.

**Agents never apply, destroy, upload or launch.** The only planning an agent does is the
read-only `terraform plan` of `base` and of `emr-run` by infra-engineer, authorized by decision
register rounds 3 (`base`) and 4 (`emr-run`), with the plan files in the session scratchpad, not
the repository. Every mutating or paid command in sections 3 and 6 (upload, apply, destroy,
bucket emptying) is run by the human, after a separate explicit approval of paid execution that
names the account, Region, resources, cost cap and maximum run time (docs/agents.md section 5,
D2). The read-only checks (the preflight in section 3.1, the status in section 3.5, the checks in
section 6.3 and the other read-only `aws` checks) may also be run by agents.

## 1. Architecture

```text
                       us-east-2, dedicated VPC 10.42.0.0/16 (root `base`)
 human laptop          +------------------------------------------------------------+
  preflight  ----read-->| public subnet 10.42.0.0/24 (map public IP), IGW, 1 route   |
  upload  --S3 PUT-->   |   table, S3 gateway endpoint (free). No NAT gateway.       |
  fetch   <--S3 GET--   |                                                            |
                        |   EMR cluster (root `emr-run`, emr-spark-8.2.0)            |
                        |     primary m5.xlarge  [SG emr-primary: no inbound rules]  |
                        |     core    m5.xlarge  [SG emr-core:    no inbound rules]  |
                        |     step: timeout --kill-after=120 2700 spark-submit ...   |
                        +-----------------------------|------------------------------+
                                                      | s3a:// and s3:// (instance role)
                        S3 run bucket scholarchain-emr-run-<suffix>
                          input/ jars/ config/  (read)   output/ work/ emr-logs/ spark-events/ (read-write)
```

| Root | Resources | Lifetime |
|---|---|---|
| `base` | S3 bucket (SSE-S3, public access block x4, BucketOwnerEnforced, TLS-only policy, lifecycle, versioning off, `force_destroy = false`) and one zero-byte folder marker object `spark-events/` (section 1.4); EMR service role (`AmazonEMRServicePolicy_v2` + inline `iam:PassRole` of the instance role to `ec2.amazonaws.com`); EC2 instance role, inline S3 policy and instance profile; `AWSServiceRoleForEMRCleanup`; VPC, subnet, IGW, route table, default route, association, S3 gateway endpoint; EMR-managed primary and core security groups and one egress rule each | The phase |
| `emr-run` | One `aws_emr_cluster` with the GraphRun step inline | One run; destroyed after every run |

- **Tags:** every resource gets `project=scholarchain` (provider `default_tags`). The cluster, the
  subnet, the VPC and both security groups also carry
  `for-use-with-amazon-emr-managed-policies=true`, which `AmazonEMRServicePolicy_v2` requires.
- **Region:** `us-east-2` only, hard-coded in both providers. The account ID is never written in
  this repository; IAM conditions take it from `aws_caller_identity` at plan time.
- **Wiring:** `emr-run` reads the `base` outputs through `terraform_remote_state` with the local
  backend (`../base/terraform.tfstate`, read-only). This is simpler than copying seven IDs into
  variables by hand.
- **Backend:** local in both roots (P7 undecided). `terraform.tfstate*`, `*.tfplan` and
  `.terraform/` are gitignored by the repository `.gitignore` (checked: lines "`.terraform/`",
  "`*.tfstate`", "`*.tfstate.*`", "`*.tfplan`"). State holds resource IDs and ARNs, so keep it
  local and never commit or share it. `.terraform.lock.hcl` **is** meant to be committed.

### 1.1 IAM details

Instance role (no managed `AmazonElasticMapReduceforEC2Role`):

| Statement | Actions | Resources |
|---|---|---|
| BucketLevel | `s3:ListBucket`, `s3:GetBucketLocation`, `s3:ListBucketMultipartUploads` | the bucket |
| ReadInputsJarsConfig | `s3:GetObject` | `input/*`, `jars/*`, `config/*` |
| ReadWriteRunPrefixes | `s3:GetObject`, `PutObject`, `DeleteObject`, `AbortMultipartUpload`, `ListMultipartUploadParts` | `output/*`, `work/*`, `emr-logs/*`, `spark-events/*` |
| HeadBareDirectoryKeys | `s3:GetObject` | the exact keys `spark-events`, `spark-events_$folder$`, `output`, `work` (no wildcard) |

Why `HeadBareDirectoryKeys` (review R-I2R N1, from the reviewer's knowledge of S3A and EMRFS,
not verified by a run): to decide whether a path such as `s3a://<bucket>/spark-events` is a file
or a directory, S3A and EMRFS first send a HEAD to the bare key without a trailing slash. HEAD
needs `s3:GetObject`. Without that permission on the exact key, S3 answers **403** instead of
**404** for a missing object, and S3A and EMRFS treat 403 as an error, not as "no such file", so
Spark could fail at its event-log folder check at start-up, and output or scratch paths could fail
the same way. The grant is four exact object names that never hold data; it allows no listing,
no write, and nothing under any other prefix.

`spark-events_$folder$` (review R-P1 F2; **unverified**, from the reviewer's knowledge, not
checked by a run or in documentation): EMRFS, which serves the `s3://` event-log directory, may
also probe the legacy folder-marker key `<bucket>/spark-events_$folder$` when it decides whether
`spark-events` is a directory. Without the grant such a probe gets 403 instead of 404, which costs
at worst one failed attempt. The fix adds exactly that key, read-only, inside `base`; `emr-run` is
unchanged. No other `_$folder$` key is added. `input`, `jars`, `config` and `emr-logs` are not
added: the run reads inputs below `input/hadoop` and `input/er` (covered by `input/*`), fetches the
jar and the configuration by full key, and EMR writes logs below `emr-logs/<cluster-id>/`. If a
run shows a 403 on another bare key, the fix is a reviewed addition of that exact key.

Additions to the work order, each read-only metadata on the one bucket:
- `s3:GetBucketLocation`: EMRFS (the `s3://` jar fetch and event-log writes) and the EMR log
  pusher look up the bucket Region.
- `s3:ListBucketMultipartUploads`: S3A lists pending multipart uploads under a path before it
  aborts them (output commit and cleanup).

What the on-cluster agents need beyond this is **unverified**. Basis for the choice: on current
EMR releases, the instance controller and log pusher use the instance profile only for the log
URI, and the step runner fetches `command-runner.jar` locally. If the cluster fails to provision
or to push logs, the failure is visible as the cluster state-change reason
(`scripts/emr-run-status.sh`); the fix is a reviewed policy addition, never the managed policy
wholesale.

`GraphRun` writes only under the graph root (`output/graph/...`, including its
`_work/run=<label>/` staging and checkpoint folders) and reads `input/` and `config/`; the event
log goes to `spark-events/`.

### 1.2 Service-linked role

`base` creates `AWSServiceRoleForEMRCleanup` explicitly (`aws_iam_service_linked_role`), rather
than relying on EMR to create it at first launch: the role is then visible in the reviewed plan,
the I1 read-only check found it absent, and `terraform destroy` of `base` removes it afterwards.
If it exists by the time of the plan, the apply fails with "has been taken"; set
`create_emr_cleanup_service_linked_role = false`. Read-only check:
`aws iam get-role --role-name AWSServiceRoleForEMRCleanup`.

### 1.3 Cluster and step

- `emr-spark-8.2.0` (Spark 4.1.3-amzn-0, Scala 2.13.17, Hadoop 3.4.2-amzn-3, Java 17 by default,
  so no Java setting is made). Applications: Spark.
- 1 primary + 1 core `m5.xlarge`, on-demand, EMR default EBS.
- `keep_job_flow_alive_when_no_steps = false`, `auto_termination_policy.idle_timeout = 900`,
  `termination_protection = false`, log URI `s3://<bucket>/emr-logs/`.
- Spark sizing for one `m5.xlarge` core node (4 vCPU, 16 GiB; YARN NodeManager memory 12288 MiB
  and 4 vCores, the EMR defaults for this type, from the EMR task-configuration table, not re-read
  in this run). Memory and vCores both fit, counting the client-mode application master (review
  R-I2 F7), so the sizing holds whether the Capacity Scheduler counts memory only
  (`DefaultResourceCalculator`) or memory and vCores (`DominantResourceCalculator`); which one
  emr-spark-8.2.0 configures was not re-read:

| Setting | Value | Why |
|---|---|---|
| `spark.dynamicAllocation.enabled` | `false` | fixed, reproducible executor count |
| `spark.executor.instances` / `cores` | 1 / 3 | 3 vCores for the executor |
| `spark.yarn.am.cores` | 1 | set explicitly; executor 3 + AM 1 = 4 vCores = the node's vCPUs |
| `spark.executor.memory` / `memoryOverhead` | 8g / 1g | 1 x 9216 MiB |
| `spark.yarn.am.memory` | 512m (+384m overhead) | client-mode AM on the core node: 896 MiB; total 10112 <= 12288 MiB |
| `spark.driver.memory` | 4g | driver on the primary node (client mode), outside YARN |
| `spark.eventLog.enabled` / `dir` | `true` / `s3://<bucket>/spark-events/` | event logs kept until the bucket is emptied (section 6.2), no lifecycle expiry; the folder exists before the run (section 1.4) |
| `spark` classification `maximizeResourceAllocation` | `false` | the numbers above stay in force |
| `core-site` `fs.s3a.endpoint.region` | `us-east-2` | see below |

- The step (`command-runner.jar`, `ActionOnFailure = TERMINATE_CLUSTER`):

```text
timeout --kill-after=120 2700 spark-submit --master yarn --deploy-mode client --class scholarchain.spark.GraphRun \
  s3://<bucket>/<jar_key> \
  --curated-root s3a://<bucket>/input/hadoop --hadoop-run <hadoop_run_id> \
  --er-root s3a://<bucket>/input/er --er-run <er_run_id> \
  --graph-root s3a://<bucket>/output/graph --graph-run <graph_run_id> \
  --started-at <started_at> --config s3a://<bucket>/<config_key> [--master <graphrun_master>]
```

  The exact list is the `spark_submit_args` output and appears in the plan.

- **Step bound (review R-I2 F2):** GNU `timeout` sends SIGTERM to spark-submit at 2,700 s and,
  if it is still running 120 s later (for example a driver hanging in shutdown hooks), SIGKILL.
  **Worst-case step time: 2,700 + 120 = 2,820 s (47 minutes).** A Terraform precondition refuses
  any plan whose step does not begin `timeout --kill-after=<1..120> <=2700 spark-submit`. EMR's
  idle auto-termination does not apply while a step is running, so this bound is what ends a
  hung step.

- **`--config` over `s3a://` (verified by reading the code and in run e301):**
  `GraphRun.readConfigText` (`modules/spark/src/main/scala/scholarchain/spark/GraphRun.scala`)
  reads any path containing `:/` with `Files.readText`, which opens it through
  `FileSystem.get(new URI(uri), conf)` (`Files.scala`). So an `s3a://` config is read through the
  Hadoop S3A file system. The `conf` there is the plain `new Configuration()` built in
  `GraphRun.main`, before any SparkSession exists; it loads `core-site.xml` from the classpath
  (spark-submit puts the EMR Hadoop configuration directory on it), not `spark.hadoop.*`
  settings. That is why the S3A Region is set through the `core-site` classification. Input
  discovery uses the same configuration. Verified in run e301 (`emr-run-report-e301.md` §6): S3A
  with the instance-profile credentials worked on the client-mode driver of emr-spark-8.2.0;
  every read and write used `s3a://`.
- **`--master`:** variable `graphrun_master`. **Leave empty; spark-submit `--master yarn`
  supplies it (SPARK.md §1.0).** Empty is the default and omits the argument. Since work order
  S6, GraphRun takes the master from `spark.master` when `--master` is omitted (before S6 it
  defaulted to `local[*]` and forced a loopback driver, I1 finding F1). GraphRun accepts an
  explicit `yarn` (equal) and exits 2 on any other value, so the variable's validation admits only
  `""` and `"yarn"`. The step's GraphRun arguments match the cluster argument list in SPARK.md
  §1.0 exactly (`--curated-root`, `--hadoop-run`, `--er-root`, `--er-run`, `--graph-root`,
  `--graph-run`, `--started-at`, `--config`, all roots `s3a://`). The jar must be built after S6
  and after the D1 re-pin to Spark 4.1.3 / Hadoop 3.4.2.
- **Provenance:** the cluster tags record `scholarchain:graph-run`, `hadoop-run`, `er-run`,
  `started-at`, `jar-key`, `jar-sha256` and `config-key`. The upload script stores the jar's
  SHA-256 as S3 object metadata and as an S3 SHA-256 checksum.

### 1.4 The spark-events/ folder (review R-I2 F1)

Spark checks at SparkContext start that `spark.eventLog.dir` is an existing directory and fails
otherwise. On S3 a "folder" exists for EMRFS and S3A only when an object is at or under the
prefix. Choice: `base` creates the zero-byte folder marker `spark-events/`
(`aws_s3_object.spark_events_marker`), the same object the S3 console's "Create folder" writes.

- **No lifecycle rule expires anything under `spark-events/`** (review R-P1 F1, decision O26), so
  the marker never expires. The earlier `expire-spark-events` rule, which relied on an
  `object_size_greater_than = 0` filter that the provider may drop, was removed. The bucket keeps
  two rules: `expire-emr-logs` (prefix `emr-logs/`) and `abort-incomplete-multipart-uploads`
  (empty filter, no expiration, so it deletes no object). Event logs stay until the human empties
  the bucket at the end of the phase (section 6.2); they are small, so the storage costs cents.
- `emr-run` reads the marker at plan time (`data.aws_s3_object.spark_events_marker`, a HeadObject
  with the human's credentials), and a precondition requires it to be the zero-byte object. If the
  bucket was emptied, the `emr-run` plan fails; a new reviewed plan of `base` re-creates the
  marker.
- Other prefixes need no marker: EMR creates `emr-logs/<cluster-id>/` itself, and GraphRun
  creates its own output folders.
- Verified in run e301 (`emr-run-report-e301.md` §6): EMRFS on emr-spark-8.2.0 accepted the
  marker and wrote the event log under `spark-events/eventlog_v2_<application>/`. The
  alternative (a marker written by the upload script) was not chosen, because Terraform then
  would not show or remove the object.
- **Order at teardown (review R-I2R N4):** every plan of `emr-run`, including the destroy plan,
  reads the marker and checks it. So **destroy `emr-run` first, then empty the bucket or delete
  the marker** (section 6). Emptying the bucket deletes the marker too; Terraform then finds it
  gone and the teardown of `base` is not blocked by it.
- If the marker is already gone while an `emr-run` cluster is still in state, the normal destroy
  plan fails at the data source or its precondition. Fallback, after a recorded approval:
  `terraform plan -destroy -refresh=false -out=emr-run-destroy.tfplan` in `emr-run`, review it
  (1 to destroy, the cluster only), then run it as in section 6.1; or `terraform destroy
  -refresh=false`. `-refresh=false` skips reading the data sources and the remote state, so the
  missing marker no longer stops the plan. Afterwards confirm with section 6.3 that no cluster is
  left.
- Two read-only checks confirm that nothing expires the marker: the base plan review and the
  lifecycle check after the apply (both section 3.2), which the preflight repeats with
  `--bucket` (section 3.1).

## 2. Cost (from report I1, Pricing API, us-east-2)

| Item | Rate |
|---|---|
| EC2 m5.xlarge | $0.192/h |
| EMR fee, m5.xlarge | $0.048/h |
| Public IPv4 | $0.005/h |
| EBS (EMR defaults) | about $0.0104/h |
| **Per node-hour, all-in** | **$0.2554** |
| S3 storage and requests (up to 1 GB, 20k PUT/LIST, 200k GET) | about $0.25 |
| **One 1-hour run, 1 primary + 1 core** | **about $0.76** |
| Three attempts | about $2.30 |
| Left running 24 h (the failure this design prevents) | $12.26 |
| **Worst-case step time** (`timeout --kill-after=120 2700`) | **2,820 s = 47 min** |
| Worst-case attempt: step 2,820 s plus about 13 min provisioning and termination (estimate, not measured), 2 nodes | 2 x 1 h x $0.2554 = $0.51, plus S3 about $0.25: **about $0.76** |
| Three worst-case attempts | about $2.30, inside the $3 cap |

- **Cost cap: $3** for the bounded run including retries. **Step bound: SIGTERM at 45 minutes,
  SIGKILL by 47 minutes (2,820 s)** (`timeout --kill-after=120 2700`). **Idle bound: 15 minutes**
  (auto-termination; it applies only while no step is running).
- If provisioning and termination together take longer than about 13 minutes, an attempt bills a
  little over one hour per node. EMR and EC2 bill per second (one-minute minimum), so every extra
  10 minutes adds about $0.09 for the two nodes.
- `base` alone costs nothing per hour: no NAT gateway, a free gateway endpoint, no instances; the
  bucket costs cents (about 50 MB of inputs: 78 Hadoop files, 15.6 MB, and 16 ER files, 33.4 MB,
  measured by the preflight on the Phase 6 backup inputs).
- Account budget: $25 a month (I1).

## 3. Human command sequence

All from the repository root unless stated. Set the profile you use for the run
(not an agent profile): `export AWS_PROFILE=<your profile>`.

### 3.1 Preflight (read-only; agents may also run it)

```bash
scripts/emr-preflight.sh \
  --hadoop-root <local Hadoop output root> --hadoop-run run1:<uuid> \
  --er-root <local ER root> --er-run run1:<uuid> \
  --jar modules/spark/target/scala-3.3.9/scholarchain-spark-0.1.0-SNAPSHOT.jar \
  --config <graph run configuration> \
  [--bucket <bucket_name>]
```

Give `--bucket <bucket_name>` (the `bucket_name` output of `base`) once `base` exists, that is,
when you rerun the preflight after section 3.2 and before the upload; it adds the read-only
lifecycle check (line `OK    lifecycle: no rule expires spark-events/ ...`). The check fails if
any stored rule with an `Expiration` has an empty or absent prefix (the whole bucket, including
tag-only or size-only filters), a prefix that is a leading part of `spark-events/`, or a prefix
under `spark-events/`; rules without an `Expiration`, such as the abort-multipart rule with its
empty filter, pass. Before `base` exists, leave `--bucket` out. With `--skip-aws` the lifecycle
check is skipped and an `INFO` line says so.

Must print `PREFLIGHT PASSED`, `active EMR clusters in us-east-2: 0`, and the jar SHA-256 to use
as `jar_sha256`. If the configuration names a benchmark-pairs file, it must be an `s3a://` URI
under `input/` or `config/` and uploaded too.

### 3.2 Base: init, plan, review, apply

```bash
cd infra/terraform/base
terraform init                       # local backend; fetches hashicorp/aws 6.73.0
terraform plan -out=base.tfplan
terraform show -no-color base.tfplan > base.plan.txt
shasum -a 256 base.tfplan            # record this checksum with the approval
```

Review `base.plan.txt`: 26 resources to add (including the `spark-events/` marker object),
0 to change, 0 to destroy; Region us-east-2;
the bucket policy denies non-TLS; no `ingress` anywhere; no NAT gateway; the IAM statements match
section 1.1 (including the four exact keys of `HeadBareDirectoryKeys`); **the lifecycle
configuration holds exactly two rules, `expire-emr-logs` (filter `prefix = "emr-logs/"`, with
`expiration`) and `abort-incomplete-multipart-uploads` (empty filter, no `expiration`), and no
rule mentions `spark-events/`** (review R-P1 F1; if any other rule appears, stop).

Immediately before the apply (review R-P1 F4), rerun the read-only service-linked-role check;
the plan creates `AWSServiceRoleForEMRCleanup`, and the apply fails if EMR created it meanwhile:

```bash
aws iam get-role --role-name AWSServiceRoleForEMRCleanup   # expect NoSuchEntity
```

If the role now exists, do not apply this plan: set `create_emr_cleanup_service_linked_role =
false` and ask for a new reviewed plan (section 1.2). Then, after recording the approval and the
checksum under `docs/agent-runs/`:

```bash
shasum -a 256 base.tfplan            # must equal the recorded checksum
terraform apply base.tfplan
terraform output                     # bucket_name and the IDs used by emr-run
```

Read-only check after the apply (review R-P1 F1): S3 must hold no rule that expires
`spark-events/`.

```bash
aws s3api get-bucket-lifecycle-configuration --region us-east-2 \
  --bucket "$(terraform output -raw bucket_name)"
```

Expect the two rules above: `expire-emr-logs` with `"Filter": {"Prefix": "emr-logs/"}` and an
`Expiration`, and `abort-incomplete-multipart-uploads` with an empty filter and no `Expiration`.
The preflight does the same check when given `--bucket <bucket_name>` (line
`OK    lifecycle: no rule expires spark-events/ ...`). If any rule with an `Expiration` can reach
`spark-events/` or the whole bucket, do not launch: record it and ask infra-engineer for a
reviewed fix.

### 3.3 Upload (human only, at an interactive terminal)

```bash
scripts/emr-upload-inputs.sh --i-am-the-human-and-approved \
  --bucket "$(terraform -chdir=infra/terraform/base output -raw bucket_name)" \
  --hadoop-root <...> --hadoop-run run1:<uuid> --er-root <...> --er-run run1:<uuid> \
  --jar <jar> --jar-key jars/<name>.jar --config <config> --config-key config/<name>
```

It prints the planned uploads, asks you to type `upload` at the terminal, refuses to write into
non-empty input prefixes or over existing jar or config keys, and ends with object-count and
jar-SHA checks and the `emr-run` variable values.

What keeps it human-only (reviews R-I2 F3 and R-I2R N3), stated exactly:
- the required flag `--i-am-the-human-and-approved`;
- the confirmation is read from the controlling terminal (`/dev/tty`), never from standard input,
  and there is no `--yes`. This stops plain non-interactive callers, such as the agent Bash tool,
  which has no terminal: the script refuses (exit 2) before any AWS call. **It is not a hard
  barrier:** a caller that runs the script inside a pseudo-terminal wrapper (for example
  `script(1)`, `expect`, or a pty library) can feed the confirmation;
- so the remaining barriers are: no permission allow rule matches the script, so an agent's
  attempt raises a permission prompt for the human; and policy (docs/agents.md section 5).

**The guard hook does not block this script.** A guard rule naming it is a pending
factory-engineer item (a constitutional change with human ratification), recorded for the human.

AWS errors (review R-I2 F5): an empty input prefix, and a not-found (404 / NoSuchKey) jar or
config key, count as absent; any other AWS error (access denied, no such bucket, network)
aborts with exit 1 before any upload.

### 3.4 Launch: plan and apply of emr-run

Write `infra/terraform/emr-run/run.auto.tfvars`. It holds no secrets, only run IDs and keys, but
it is per-run input: copy it into the run's evidence under `docs/agent-runs/` and do not commit it
under `infra/` (`.gitignore` ignores `/infra/terraform/**/run.auto.tfvars`, work orders B1 and B2):

```hcl
graph_run_id  = "run1:<uuid>"
hadoop_run_id = "run1:<uuid>"
er_run_id     = "run1:<uuid>"
started_at    = "2026-11-21T18:00:00Z"
jar_key       = "jars/<name>.jar"
jar_sha256    = "<64 hex from preflight>"
config_key    = "config/<name>"
# graphrun_master = ""   # leave empty; spark-submit --master yarn supplies it (SPARK.md §1.0)
```

```bash
cd infra/terraform/emr-run
terraform init
terraform plan -out=emr-run.tfplan
terraform show -no-color emr-run.tfplan > emr-run.plan.txt
shasum -a 256 emr-run.tfplan
```

Review: 1 to add (`aws_emr_cluster.graph_run`); release `emr-spark-8.2.0`; two `m5.xlarge`
groups of 1; `keep_job_flow_alive_when_no_steps = false`; `idle_timeout = 900`; the step args
begin `timeout --kill-after=120 2700 spark-submit --master yarn --deploy-mode client`; `action_on_failure =
TERMINATE_CLUSTER`; the tags.

Read-only check before the launch (review R-P1 F3): EMR block public access must be on, so EMR
refuses to launch a cluster whose security groups allow public inbound traffic on any port other
than the permitted ones:

```bash
aws emr get-block-public-access-configuration --region us-east-2
```

Expect `"BlockPublicSecurityGroupRules": true` and, under `PermittedPublicSecurityGroupRuleRanges`,
at most the AWS default exception (port 22; from AWS documentation as remembered, not re-read
here). If it is off, stop and ask before the launch (turning it on is
an account setting, outside this Terraform). Then, after approval and the checksum check:

```bash
terraform apply emr-run.tfplan        # this is the launch; billing starts
terraform output cluster_id
```

Read-only check after the launch (review R-P1 F3): `base` declares no ingress rule, but EMR adds
its own rules to the EMR-managed security groups at launch. Inspect them:

```bash
aws ec2 describe-security-groups --region us-east-2 \
  --group-ids "$(terraform -chdir=infra/terraform/base output -raw emr_primary_security_group_id)" \
              "$(terraform -chdir=infra/terraform/base output -raw emr_core_security_group_id)"
```

Expect what run e301 observed (read-only, 2026-11-23, `emr-run-report-e301.md` §6): ingress on
both groups only from the two EMR groups themselves (TCP, UDP and ICMP, all ports), plus TCP 8443
on the primary group from the AWS-managed prefix list for the EMR service, and **no CIDR ingress**
(no `0.0.0.0/0`, `::/0` or other). Anything else: terminate through the `emr-run` teardown
(section 6.1) and record it.

### 3.5 Status (read-only)

```bash
scripts/emr-run-status.sh --cluster-id j-XXXXXXXXXXXXX
```

Repeat until the cluster is `TERMINATED` (step `COMPLETED`) or `TERMINATED_WITH_ERRORS`.

### 3.6 Fetch results

```bash
scripts/emr-fetch-results.sh --bucket <bucket_name> --graph-run run1:<uuid> \
  --dest <new local folder> --cluster-id j-XXXXXXXXXXXXX
```

Exit 0 only if `graph/run=<label>/_RUN_COMPLETE.json` was fetched. `FETCH.txt` records the
source, the file count and the marker SHA-256.

### 3.7 Destroy emr-run (after every run): see section 6.

## 4. What happens on failure

- **Step fails or exceeds 45 minutes:** `timeout` sends SIGTERM at 2,700 s and exits 124; if
  spark-submit is still running 120 s later, `timeout` sends SIGKILL and exits 137, so the step
  ends by 2,820 s at the latest (or GraphRun exits 1 or 2 by itself); the step is `FAILED`, and
  `ActionOnFailure = TERMINATE_CLUSTER` terminates the cluster. GraphRun removes its own `_work/`
  folder on failure before publication (best effort); nothing is published without
  `_RUN_COMPLETE.json`.
- **Cluster cannot start a step (bootstrap or provisioning failure):** EMR terminates it with
  errors; the reason is in `scripts/emr-run-status.sh`.
- **Anything left idle:** auto-termination after 15 minutes idle.
- **In every case** the human then runs `terraform destroy` in `emr-run` (section 6) and checks
  that nothing remains. A retry is a new `graph_run_id` and a new apply, inside the $3 cap.
- `terraform apply` of `emr-run` may itself report an error if the cluster terminates before the
  provider's create wait ends (a very fast failure). The cluster is then in state as tainted or
  absent; run section 6 regardless.

## 5. Pins

| Pin | Value | Where |
|---|---|---|
| Terraform CLI | `= 1.17.0` | `required_version` in the `versions.tf` of `base`, `emr-run`, `storage-it`, `neptune-it`, `foundation`, `network`, `identity`, `data`, `neptune`, `runtime`, `workflow` and `observability` |
| AWS provider | `= 6.73.0` | `required_providers` in every `versions.tf`; hashes in each `.terraform.lock.hcl` (the Phase 7 and Phase 12 lock files are byte-identical copies of the `base` lock file, SHA-256 `bb53926c…f7b497a`) |
| EMR release | `emr-spark-8.2.0` | `emr-run/main.tf` `local.release_label` |

**Ledger question for the human:** CLAUDE.md says every pinned dependency version lives in the
single version ledger, and docs/agents.md section 3.2 defines that ledger as `project/Versions.scala`,
`project/plugins.sbt` and `project/build.properties`. Terraform pins cannot be read from there by
Terraform and are not sbt dependencies. They live in the `versions.tf` files and lock files
above. Whether this is an accepted exception, or the ledger definition should name these files,
is for the human (a ledger amendment is factory-engineer's, with ratification).

Provider download: each `terraform init` fetched a 184,798,278-byte archive (about 185 MB,
darwin_amd64), which unpacks to about 808 MB per root. Two roots mean two copies unless
`TF_PLUGIN_CACHE_DIR` is set.

## 6. Teardown (human)

### 6.1 After every run

```bash
cd infra/terraform/emr-run
terraform plan -destroy -out=emr-run-destroy.tfplan   # review: 1 to destroy, the cluster only
terraform apply emr-run-destroy.tfplan                 # or: terraform destroy
```

A cluster that already terminated itself is simply removed from state.
After a self-terminated run, the destroy plan must show exactly `aws_emr_cluster.graph_run`
(1 to destroy) and nothing from `base`; the two `data` sources are not destroyed.

The destroy plan of `emr-run` reads the `spark-events/` marker (section 1.4). If the marker is
gone, use the fallback there: `terraform plan -destroy -refresh=false -out=emr-run-destroy.tfplan`
(or `terraform destroy -refresh=false`), then section 6.3.

### 6.2 After the phase

1. Fetch everything worth keeping (section 3.6).
2. **`emr-run` must already be destroyed (section 6.1) before this step** (review R-I2R N4):
   its plans read the marker that step 3 deletes. Confirm `terraform state list` in `emr-run`
   prints nothing.
3. **Empty the bucket (human data deletion; record the approval):**
   `aws s3 rm s3://<bucket_name> --recursive`. `force_destroy = false`, so `base` cannot be
   destroyed while objects remain. Versioning is off, so no old versions remain. **This is the
   step that removes the Spark event logs under `spark-events/`**: no lifecycle rule expires them
   (review R-P1 F1), so fetch any you want to keep first. It also removes the marker.
4. Destroy `base`:

```bash
cd infra/terraform/base
terraform plan -destroy -out=base-destroy.tfplan       # review: every base resource, nothing else
terraform apply base-destroy.tfplan
```

   EMR adds rules between the two security groups at launch; `revoke_rules_on_delete = true`
   removes them so the groups can be deleted. If the service-linked role deletion reports that
   EMR resources still use it, wait a few minutes and repeat.

   **Account-wide role (review R-P1 F4):** destroying `base` deletes `AWSServiceRoleForEMRCleanup`,
   which is account-wide, not specific to ScholarChain. If another EMR workload in this account
   uses it, it loses the role until EMR re-creates it on demand at its next cluster launch. With
   `create_emr_cleanup_service_linked_role = false` (role created elsewhere), `base` neither
   creates nor deletes it.

### 6.3 Confirm nothing remains (read-only)

```bash
aws emr list-clusters --active --region us-east-2 --query 'length(Clusters)'        # 0
aws ec2 describe-instances --region us-east-2 \
  --filters Name=instance-state-name,Values=pending,running,stopping,stopped \
            Name=tag:project,Values=scholarchain --query 'length(Reservations)'      # 0
aws ec2 describe-network-interfaces --region us-east-2 \
  --filters Name=vpc-id,Values=<vpc id from the base state or plan> \
  --query 'length(NetworkInterfaces)'                                               # 0
aws ec2 describe-vpcs --region us-east-2 --filters Name=tag:project,Values=scholarchain \
  --query 'length(Vpcs)'                                                             # 0 after base
aws s3api list-buckets --query "Buckets[?starts_with(Name, 'scholarchain-emr-run-')].Name"  # [] after base
```

EMR nodes carry the cluster tags, including `project=scholarchain`, so the instance filter finds
them. Terminated instances disappear from listings about an hour after termination.

## 7. Security checklist (manual; tfsec and checkov are not installed)

This table covers `base` and `emr-run`. The Phase 12 extension is section 13.8.

| Check | Where |
|---|---|
| No ingress from 0.0.0.0/0 (no ingress rules declared; EMR adds its own at launch, checked read-only in section 3.4) | `base/network.tf`: only `aws_vpc_security_group_egress_rule` resources |
| Least-privilege IAM | `base/iam.tf`; section 1.1 |
| Encryption at rest | SSE-S3 (AES256); no bucket key setting (it affects only SSE-KMS, review R-I2 F11) |
| Public access block | all four settings true; BucketOwnerEnforced (ACLs disabled) |
| TLS only | bucket policy denies `aws:SecureTransport = false` and TLS < 1.2 |
| No secrets | none in Terraform or scripts |
| Account-ID redaction (review R-I2 F6) | Every AWS call in the four scripts prints its standard error only through `redact`: the preflight captures `2>&1` and prints through `redact`; the other three use the `aws_r` wrapper. Standard output is redacted where a script prints AWS data (preflight, run-status), and the standard output of every `aws s3 cp` in upload and fetch goes through `redact` too (`aws_rr`, review R-I2R NIT); otherwise upload and fetch print only their own values (bucket, keys, counts, SHA-256). `redact` replaces each run of exactly 12 digits, so the 26-digit generated bucket suffix stays readable. |
| No NAT gateway | none declared; public subnet with IGW and a free S3 gateway endpoint |
| Self-termination | no keep-alive, 15-min idle auto-termination, `timeout --kill-after=120 2700` (worst case 2,820 s), `TERMINATE_CLUSTER` |
| S3 gateway endpoint policy | default full access, kept (review R-I2 F12, accepted): EMR provisioning reads AWS-owned buckets whose names are not a documented stable list; run-bucket access is limited by the role and bucket policies |

## 8. Accepted review notes (review R-P1 NITs; documented, no code change)

- **F5:** the `iam:PassRole` condition in `base/iam.tf` uses `StringEquals` on
  `iam:PassedToService = ec2.amazonaws.com`, where AWS examples use `StringLike` with
  `ec2.amazonaws.com*`. In the `aws` partition the service principal is exactly
  `ec2.amazonaws.com`, so `StringEquals` is correct and kept.
- **F6:** the dedicated VPC's default security group is not used by any resource and is left at
  its AWS defaults (it is not managed by Terraform).
- **F7:** `s3:DeleteObject` on `spark-events/*` also covers the `spark-events/` marker itself, so
  the instance role could delete it. The `emr-run` precondition
  (`data.aws_s3_object.spark_events_marker`, section 1.4) catches a deleted marker at the next
  plan, and a reviewed plan of `base` re-creates it.

## 9. Phase 7 root `storage-it` (bounded storage integration stack)

Authority: work order I7, decisions B-25 and P7-0 (`docs/agent-runs/phase-07/decision-register.md`).
Design source: `modules/storage/STORAGE.md` sections 3.8, 4, 5.2, 5.6, 9, 11. **Nothing in this
section has been planned, applied or deployed.** P7-0 forbids every live AWS request in Phase 7,
including `terraform plan`. Each step below is for the human, after a separate explicit approval
that names the account, Region, resources, cost cap and the test window (B-25).

### 9.1 What it creates

| Resource | Count | Notes |
|---|---|---|
| `aws_dynamodb_table.store` | 6 | `<table_prefix>-run-ledger`, `-entity-link-cache`, `-query-session`, `-evidence-bundle`, `-artifact-registry`, `-researcher-metric-cache` (default prefix `scholarchain-it`). Keys `pk` (S, hash) and `sk` (S, range) on every table (STORAGE.md section 4). On demand. No GSI or LSI, no TTL (section 4: "TTL: none"; section 4.3: QuerySession has no TTL). PITR off and deletion protection off (disposable stack). Encryption at rest with the AWS owned key. |
| `aws_s3vectors_vector_bucket.store` | 1 | Default name `scholarchain-it-vectors`, SSE-S3. ENHANCED by default for buckets created on or after 2026-09-30 [V9]; the design fits CLASSIC limits either way. |
| `aws_s3vectors_index.it_test` | 1 | `scholarchain-it-test-v1`: dimension 8, cosine, float32, non-filterable `textHash`, `textS3Uri` (`S3VectorsIT.TestIndex`, section 9). |
| `aws_s3vectors_index.production` | 0 or 5 | `researcher-profile-v1`, `collaboration-community-v1`, `paper-abstract-v1`, `collaboration-path-v1`, `topic-institution-summary-v1`; float32, metric `production_index_distance_metric` (cosine, the only accepted value since review R-P8-2 N-NIT-8), non-filterable keys of `IndexSchemas` (7 common keys since Phase 8, plus `venueEdgeId` for `paper-abstract-v1`; section 11.1). **Created only when `production_index_dimension` is set** (Phase 8: `1024`, the only accepted value). The dimension is immutable, so the default `null` creates none. |
| `aws_iam_role.loader` + inline policy | 1 + 1 | `scholarchain-it-storage-loader`, for the human-run `StorageLoadMain` and the `RequiresAws` ITs. |
| `aws_iam_role.runtime` + inline policy | 1 + 1 | `scholarchain-it-storage-runtime-ro`, read-only. |

There is no new S3 bucket. Objects go in the `base` bucket (STORAGE.md section 11 item 1:
"Existing retained bucket, a test prefix"), which is read from `../base/terraform.tfstate`
through `terraform_remote_state`. **`base` must therefore exist (applied) before `storage-it` can
be planned.**

IAM (no `*` action, no `*` resource on any data store; no delete, create or admin action):

| Role | Statement | Actions | Resources |
|---|---|---|---|
| loader | ListBucketForNotFound | `s3:ListBucket` | base bucket ARN, no `s3:prefix` condition (review R-P7 m3; see below) |
| loader | ReadGraphOutputs | `s3:GetObject` | `output/graph/*` |
| loader | PutIfAbsentStoragePrefixes | `s3:GetObject`, `s3:PutObject` | `scholarchain/semantic-context/*`, `scholarchain/reports/*`, `scholarchain/logs/*` |
| loader | IntegrationTestObjects | `s3:GetObject`, `s3:PutObject` | `it/*` |
| loader | LoaderTables | `dynamodb:GetItem`, `PutItem`, `UpdateItem`, `Query` | run-ledger, entity-link-cache, artifact-registry, researcher-metric-cache |
| loader | WriteVectors | `s3vectors:PutVectors`, `GetVectors` | test index only (explicit index ARN; the five production indexes were removed by human decision H8-7, section 11.2) |
| loader | DescribeAnyIndexInBucket | `s3vectors:GetIndex` | `<vector bucket ARN>/index/*` (review R-P7 m4; see below) |
| loader | QueryTestIndex | `s3vectors:QueryVectors` | test index only |
| runtime | ReadSummaryDocumentsAndEvidence | `s3:GetObject` | `scholarchain/semantic-context/*`, `scholarchain/reports/evidence-bundles/*` |
| runtime | ReadTables | `dynamodb:GetItem`, `Query` | all six tables |
| runtime | QueryProductionIndexes (only when the five exist) | `s3vectors:QueryVectors`, `GetVectors` | the five indexes |

Prefixes are variables (`graph_root_prefix`, `store_root_prefix`, `it_object_prefix`). The
Neptune data-plane statements of both roles come from `neptune-it` (section 10).
`s3vectors:GetIndex` as the action behind `describeIndex` is an expectation (STORAGE.md section
14 item 26 [U]); `S3VectorsIT` shows it.

**Role trust (review R-P7 n5).** Both roles trust only the principals in
`trusted_principal_arns`. The variable has no default and its validation requires at least one
IAM role or user ARN (`arn:aws:iam::<12 digits>:role/...` or `:user/...`). The account root is
not accepted and there is no fallback to it. **Before any plan, the human names their own role**,
for example `-var 'trusted_principal_arns=["arn:aws:iam::<account>:role/<your role>"]'` or a
`*.tfvars` file kept out of Git. A plan without it stops with a validation error.

**Why `s3:ListBucket` has no prefix condition (review R-P7 m3).** S3 answers a `GetObject` or
`HeadObject` of a missing key with 404 only when the caller has `s3:ListBucket` on the bucket;
without it the answer is 403. Object requests carry no `s3:prefix` key, so the earlier
prefix-conditioned grant would not have counted, and the absent-object contract (`FILE_MISSING`
in the loaders, the absent-object case of `S3ObjectStoreIT`) would have become an authorization
error. The cost is that the loader can list key names (not read contents) in the whole base
bucket. Every object-level grant (`GetObject`, `PutObject`) stays prefix-scoped. That this grant
makes S3 return 404 for this role is **[U] until the first approved `RequiresAws` window**.

**Why `GetIndex` is on `index/*` (review R-P7 m4).** `describeIndex` of an index that does not
exist must come back as not-found (`INDEX_NOT_FOUND`), not access denied, so `GetIndex` (read-only
metadata) is granted on every index ARN of this vector bucket. `PutVectors`, `GetVectors` and
`QueryVectors` stay on the explicit index ARNs. The not-found behaviour is **[U] until the first
approved `RequiresAws` window** (`S3VectorsIT`).

Open items, not granted here: writes to QuerySession and EvidenceBundle by the runtime services
(Phase 10, STORAGE.md section 4.3 open item); the ECS task trust of the runtime role (Phase
12/13).

Tags (provider `default_tags`, on every taggable resource): `project=scholarchain`,
`phase=phase-07`, `stack=storage-it`, `cost-guard=destroy-after-test`. Inline role policies
cannot carry tags.

### 9.2 Estimated cost (estimates from STORAGE.md section 11, N. Virginia prices [V10], not verified for us-east-2)

| Item | Per hour while it exists, idle | One test window (the three ITs, minutes) |
|---|---|---|
| 6 on-demand tables | no hourly charge; storage of a few KB, negligible | under $0.01 (about 60 items and a few hundred reads, even at ten times the extracted prices [U]) |
| Vector bucket + test index | no hourly charge; storage $0.06 per GB-month for 23 small vectors, negligible | under $0.001 (2-3 PUT calls billed at 128 KB each, a few queries) |
| Test objects in the base bucket | negligible | under $0.01 |
| IAM roles | free | free |
| **Total** | **about $0 per hour** | **under $0.02** |

The five production indexes add no charge while empty; they are not created by default.
Population is Phase 8.

### 9.3 Human-only steps (after a recorded approval; never by an agent)

```bash
cd infra/terraform/storage-it
terraform init                                   # local backend; hashicorp/aws 6.73.0, verified against the lock file
terraform plan -out=storage-it.tfplan \
  -var 'trusted_principal_arns=["arn:aws:iam::<account>:role/<your role>"]'   # required (n5); live read of AWS, the first billable-adjacent step
terraform show -no-color storage-it.tfplan > storage-it.plan.txt
shasum -a 256 storage-it.tfplan                  # record this checksum with the approval
```

Expected plan with the defaults: **`Plan: 12 to add, 0 to change, 0 to destroy.`** That is 6
tables, 1 vector bucket, 1 index (`scholarchain-it-test-v1`), 2 roles and 2 role policies. With
`production_index_dimension = 1024` it is 19 to add (5 indexes and the Phase 8 retrieval role
and policy), and 21 with `embedding_ingest_enabled = true` as well (section 11.4). Review: Region us-east-2;
each table has `hash_key = "pk"`, `range_key = "sk"`, `billing_mode = "PAY_PER_REQUEST"`, no
`global_secondary_index`, no `ttl`; the index has dimension 8, cosine, float32 and exactly
`textHash`, `textS3Uri` as non-filterable keys; the role policies match the table in section 9.1;
both trust policies name exactly the principals you passed, and no `:root` principal;
no `"*"` action and no `"*"` resource; the four tags on every resource. Then, after recording the
approval and the checksum under `docs/agent-runs/`:

```bash
shasum -a 256 storage-it.tfplan                  # must equal the recorded checksum
terraform apply storage-it.tfplan
terraform output                                 # values for the IT storage configuration file
```

The outputs map to the `StorageSettingsLoader` keys: `store_root` to `scholarchain.store.root`,
`graph_root` to `graph-root`, `table_prefix` to `dynamodb.table-prefix`, `vector_bucket_name`
to `vectors.bucket`. The IT profile (`SCHOLARCHAIN_STORAGE_IT_PROFILE`) assumes
`loader_role_arn`.

**Running the Phase 7 integration suites (human decision H8-6, build B8-2).** The only run path
for `RequiresAws` suites is the sbt command `awsIntegrationTest` (`project/AwsIntegrationTest.scala`).
`sbt check`, `test` and `testOnly` keep excluding the tag and keep the AWS isolation environment.
Every live run needs a recorded human approval under `docs/agent-runs/` that names the profile,
the Region, the suites and the window; the build cannot check that approval, only the opt-in.

```bash
sbt -batch "awsIntegrationTest --dry-run storage"     # offline: lists the selected suites, evaluates no task, needs no opt-in
SCHOLARCHAIN_AWS_IT=1 \
SCHOLARCHAIN_AWS_IT_PROFILE=<named profile that assumes loader_role_arn> \
SCHOLARCHAIN_AWS_IT_REGION=us-east-2 \
SCHOLARCHAIN_STORAGE_IT_CONFIRM=run1:<new test run ID> \
SCHOLARCHAIN_STORAGE_IT_CONFIG=<private storage configuration file of this stack> \
sbt -batch "awsIntegrationTest storage S3ObjectStoreIT"   # one suite first; then DynamoDbTableIT, then S3VectorsIT
```

- Without `SCHOLARCHAIN_AWS_IT=1`, a named profile in `SCHOLARCHAIN_AWS_IT_PROFILE` (not
  `default` and not `scholarchain-no-aws`) and a Region name in `SCHOLARCHAIN_AWS_IT_REGION`, the
  command refuses before it compiles or runs anything. `--dry-run` never needs the opt-in.
- The command passes the profile and Region to the forked test JVM as `AWS_PROFILE`,
  `AWS_DEFAULT_PROFILE`, `AWS_REGION`, `AWS_DEFAULT_REGION`, `SCHOLARCHAIN_STORAGE_IT_PROFILE`,
  `SCHOLARCHAIN_LIVE_AWS_PROFILE` and `SCHOLARCHAIN_LIVE_AWS_REGION` (values set directly for
  these suites are overridden). Suite variables (`SCHOLARCHAIN_STORAGE_IT_CONFIRM`,
  `SCHOLARCHAIN_STORAGE_IT_CONFIG`, `SCHOLARCHAIN_LIVE_*`) are inherited unchanged. Static,
  container and web-identity credential variables stay blank and instance metadata stays
  disabled, so the named profile is the only credential source. It never runs `markTestRun`.
- Arguments: `[--dry-run] [storage|rag] [Suite ...]`, suites by simple or fully qualified name;
  without a project, every listed suite of both projects runs, and the first failing project
  stops the run. Name the suites explicitly. The storage project also lists `NeptuneIT`, which
  needs the separate `neptune-it` stack (section 10); leave it out until that stack is approved.
- Order: these Phase 7 storage suites (non-Neptune) before the Phase 8 ingestion (section 11.4).

### 9.4 Teardown (human) and checks

Order: destroy `neptune-it` first if it exists (section 10.4). Its data-plane policies are
attached to this root's roles, and a role with an inline policy that this root does not manage
cannot be deleted.

1. Data deletion (human, record the approval): the IT objects under `it/` in the base bucket,
   `aws s3 rm s3://<bucket_name>/it/ --recursive`, and anything a test wrote under
   `scholarchain/` (Phase 7 writes none outside `it/`).
2. Destroy:

```bash
cd infra/terraform/storage-it
terraform plan -destroy -out=storage-it-destroy.tfplan \
  -var 'trusted_principal_arns=["arn:aws:iam::<account>:role/<your role>"]'   # same values as the apply (add -var production_index_dimension=1024 once Phase 8 created the indexes); expect 12 to destroy (19 with the Phase 8 indexes and retrieval role, 21 with the ingest role), nothing from base
terraform apply storage-it-destroy.tfplan
```

   Destroying the tables and indexes deletes their items and vectors. That is the human's data
   deletion, covered by the destroy approval.

3. Read-only checks (agents may run them too):

```bash
aws dynamodb list-tables --region us-east-2 \
  --query "TableNames[?starts_with(@, 'scholarchain-it-')]"                       # []
aws s3vectors list-vector-buckets --region us-east-2 \
  --query "vectorBuckets[?starts_with(vectorBucketName, 'scholarchain-it-')]"     # [] (field names [U])
aws iam get-role --role-name scholarchain-it-storage-loader                         # NoSuchEntity
aws iam get-role --role-name scholarchain-it-storage-runtime-ro                     # NoSuchEntity
aws s3 ls s3://<bucket_name>/it/                                                     # empty
```

## 10. Phase 7 root `neptune-it` (Neptune, last and separately approved)

Design source: STORAGE.md sections 3.8 and 11 item 4. Neptune is the only item with a running
hourly charge, so it has its own root and its own approval. **Nothing in this section has been
planned, applied or deployed.**

### 10.1 What it creates

Always (no hourly charge):

| Resource | Notes |
|---|---|
| 2 x `aws_subnet.neptune_private` | `10.42.16.0/24` (us-east-2a) and `10.42.17.0/24` (us-east-2b) in the base VPC. No public IP. A Neptune subnet group needs two AZs; `base` has one public subnet. |
| `aws_route_table.neptune_private` + 2 associations | Local route only: no internet gateway route, no NAT gateway. |
| `aws_vpc_endpoint.s3_private` | S3 gateway endpoint on that route table (loader prerequisite [V1]; free). Policy: `s3:GetObject`, `s3:ListBucket`, `s3:GetBucketLocation` on the base bucket only. It is a second endpoint, not a change to the base endpoint. |
| `aws_neptune_subnet_group.it` | The two private subnets. |
| `aws_security_group.neptune` | Ingress TCP 8182 only from the client group; egress TCP 443 to the S3 endpoint prefix list. No CIDR ingress. |
| `aws_security_group.neptune_client` | No ingress; egress TCP 8182 to the cluster group. For the client (section 10.3). |
| `aws_iam_role.neptune_bulk_loader` + inline policy | Trust `rds.amazonaws.com` (the service principal Neptune uses for its roles, [U] against the archived pages) with `aws:SourceAccount`. `s3:ListBucket` (prefixes `output/graph/*`, `it/*`) and `s3:GetObject` on `output/graph/*` and `it/*`: "S3 Read and List only" [V1]. |

Only with `neptune_enabled = true` (billable):

| Resource | Notes |
|---|---|
| `aws_neptune_cluster.it[0]` | `scholarchain-neptune-it`, port 8182, `iam_database_authentication_enabled = true`, bulk-loader role attached, storage encrypted (AWS managed key), `deletion_protection = false`, `backup_retention_period = 1` (minimum), `skip_final_snapshot = true`, private subnets, no public endpoint. Preconditions require `stop_by_utc` and an exact `engine_version`. |
| `aws_neptune_cluster_instance.it[0]` | One instance, `db.t4g.medium` (or `db.t3.medium`), `publicly_accessible = false`. |
| 2 inline policies on the `storage-it` roles | loader: `neptune-db:StartLoaderJob`, `GetLoaderJobStatus`, `ListLoaderJobs`, and `ReadDataViaQuery` restricted to openCypher; runtime: `ReadDataViaQuery` (openCypher) and `GetQueryStatus`. Resource: `arn:aws:neptune-db:us-east-2:<account>:<cluster resource ID>/*`. |

Never granted (STORAGE.md section 3.8): `WriteDataViaQuery`, `DeleteDataViaQuery`, `CancelQuery`,
`ResetDatabase`, `CancelLoaderJob`. Unverified items: the `neptune-db:QueryLanguage` value
strings (section 14 item 7), which is why the comparison is `StringEqualsIgnoreCase` on
`opencypher`; whether `neptune-db:connect` is still required (item 6; not granted); whether
`GetQueryStatus` carries the language key (`IfExists` is used). `NeptuneIT` shows all three. If
the loader gets `LOAD_S3_ACCESS_DENIED_ERROR`, check the endpoint policy and the egress rule
first.

Tags: as in `storage-it`, with `stack=neptune-it`. The cluster and instance also carry
`cost-guard-stop-by=<stop_by_utc>`. **Terraform does not stop anything at that time; the human
destroys.**

Inputs: the `base` state (subnet ID, from which the VPC is found, and the bucket) and the
`storage-it` state (role names, prefixes). **Both roots must be applied before `neptune-it` can
be planned**, which matches STORAGE.md section 11 ("every Neptune step last").

Role trust (review R-P7 n5): this root creates no role that a person assumes. The bulk-loader role
trusts only the Neptune service principal, and the data-plane policies attach to the two
`storage-it` roles, whose trust is the required, non-empty `trusted_principal_arns` of
`storage-it` (section 9.1; no account-root fallback). So **the human names their role in
`storage-it` before any plan of either root**; `neptune-it` has no `trusted_principal_arns`
variable, because it has no human trust policy to fill.

### 10.2 Estimated cost (estimates from STORAGE.md section 11 [V10], not verified for us-east-2)

| Configuration | Per hour | One test window (about 1 hour, `NeptuneIT`) |
|---|---|---|
| `neptune_enabled = false` (default) | $0: subnets, route table, gateway endpoint, security groups, subnet group, IAM | $0 |
| Enabled, account in the Neptune free trial (750 h of db.t3/t4g.medium, 10 M I/O, 1 GB storage, 1 GB backup, 30 days) | about $0 | about $0 for the cluster; **whether this account qualifies is unknown**, check before approval |
| Enabled, no free trial | under $0.35 for the instance (bounded by the db.r5.large example of $0.348 per hour; the t4g/t3.medium price was not visible [U]); storage $0.10 per GB-month and I/O $0.20 per million, negligible for 22 elements | **under $0.40** including a client estimated at about $0.01 per hour |
| Client network items (public IPv4, NAT gateway, interface endpoints) | not looked up [U] | depends on section 10.3 |
| **Forgotten cluster, no trial** | about $0.35 | **about $8 per day; reaches the $25 ceiling in about three days** |

### 10.3 In-VPC client: TODO (human decision)

The cluster is reachable only inside the VPC [V6]. STORAGE.md section 11 names "a small EC2
instance or a Lambda function" and does not choose, and each choice has network charges that
were not priced. So this root creates **no client**, only the client security group
(`neptune_client_security_group_id` output). The options, for the human:

- **A. EC2 in the base public subnet** (smallest Graviton or burstable instance), public IPv4,
  no inbound rule, reached through SSM Session Manager over the internet gateway, instance
  profile allowed to assume the loader role. Adds the instance (estimated about $0.01 per hour
  [U]) and a public IPv4 address ($0.005 per hour, the Phase 6 Pricing API rate in section 2). It
  needs a JDK, sbt and a checkout of the repository on the instance to run `NeptuneIT`, plus an
  AMI choice. Recommended as the cheapest option without a NAT gateway or interface endpoints.
- **B. EC2 in a private subnet** with SSM interface endpoints (`ssm`, `ssmmessages`,
  `ec2messages`). These bill per endpoint per AZ per hour [U], which is likely more than A for
  one hour. It also needs a way to fetch the JDK and the repository without internet access.
- **C. Lambda in the private subnets.** No hourly charge, but `NeptuneIT` is an MUnit suite run
  by sbt, so this would need a separate packaged test harness (build-engineer packaging plus new
  code). Not a fit for Phase 7.

After the human chooses, infra-engineer adds the client in a reviewed change: a `count` behind
its own flag, the needed egress rules on the client group, and the instance profile.

### 10.4 Human-only steps (after a separate recorded approval with the stop time; never by an agent)

1. Read-only checks before the approval: whether the free trial applies, an engine version that
   offers the class
   (`aws neptune describe-orderable-db-instance-options --engine neptune --db-instance-class db.t4g.medium --region us-east-2`),
   and that no Neptune cluster exists yet
   (`aws neptune describe-db-clusters --region us-east-2 --query 'length(DBClusters)'`).
2. Network only (optional, free), with the defaults:

```bash
cd infra/terraform/neptune-it
terraform init
terraform plan -out=neptune-it.tfplan
terraform show -no-color neptune-it.tfplan > neptune-it.plan.txt
shasum -a 256 neptune-it.tfplan
```

   Expected with the defaults: **`Plan: 14 to add, 0 to change, 0 to destroy.`** That is 2
   subnets, 1 route table, 2 associations, 1 endpoint, 1 subnet group, 2 security groups,
   1 ingress rule, 2 egress rules, 1 role and 1 role policy. No `aws_neptune_cluster` and no
   instance.

3. The test window (billing starts at the apply):

```bash
terraform plan -out=neptune-it.tfplan \
  -var neptune_enabled=true \
  -var stop_by_utc=<approved stop time, e.g. 2026-12-01T19:00:00Z> \
  -var engine_version=<exact version from step 1>
terraform show -no-color neptune-it.tfplan > neptune-it.plan.txt
shasum -a 256 neptune-it.tfplan                  # record with the approval
```

   Expected: **18 to add** from empty (the 14 above plus the cluster, the instance and the two
   data-plane policies), or **4 to add** after step 2. Review: `instance_class` is
   `db.t4g.medium` or `db.t3.medium`; exactly one `aws_neptune_cluster_instance`;
   `iam_database_authentication_enabled = true`; `publicly_accessible = false`;
   `deletion_protection = false`; `backup_retention_period = 1`; `skip_final_snapshot = true`;
   the ingress rule refers to the client group, with no CIDR; the data-plane policies contain
   none of the never-granted actions. Then `shasum` again, compare, and run
   `terraform apply neptune-it.tfplan`.

### 10.5 Teardown (human, by the approved stop time) and checks

```bash
cd infra/terraform/neptune-it
terraform plan -destroy -out=neptune-it-destroy.tfplan \
  -var neptune_enabled=true -var stop_by_utc=<same> -var engine_version=<same>
# expect 18 to destroy (14 if the cluster was never enabled); nothing from base or storage-it
terraform apply neptune-it-destroy.tfplan
```

To end only the billable part and keep the free network: plan with `neptune_enabled=false`
(expect 4 to destroy). Destroying the cluster deletes the graph (no final snapshot). That is the
human's data deletion, covered by the approval; the graph is reloadable from the Phase 6 CSV.

Read-only checks afterwards (agents may run them):

```bash
aws neptune describe-db-clusters --region us-east-2 \
  --query "DBClusters[?starts_with(DBClusterIdentifier, 'scholarchain-neptune-it')]"     # []
aws neptune describe-db-instances --region us-east-2 \
  --query "DBInstances[?starts_with(DBInstanceIdentifier, 'scholarchain-neptune-it')]"   # []
aws neptune describe-db-cluster-snapshots --region us-east-2 \
  --query "DBClusterSnapshots[?starts_with(DBClusterIdentifier, 'scholarchain-neptune-it')]"  # []
aws ec2 describe-instances --region us-east-2 \
  --filters Name=tag:stack,Values=neptune-it Name=instance-state-name,Values=pending,running,stopping,stopped \
  --query 'length(Reservations)'                                                          # 0
aws ec2 describe-network-interfaces --region us-east-2 \
  --filters Name=group-id,Values=<neptune security group id> --query 'length(NetworkInterfaces)'  # 0
```

Also check in the console that no Neptune cluster, instance or snapshot is left (STORAGE.md
section 11), and look at Billing a day later (billing lag, B-25).

## 11. Phase 8 additions to `storage-it` (embedding ingestion and semantic retrieval)

Authority: work order I8-1; human decision H8-5 (`docs/agent-runs/phase-08/decision-register.md`):
local Terraform configuration and offline `fmt`/`validate` only. **Nothing in this section has
been planned, applied or deployed, and no AWS request of any kind was made to write it.** Sources:
`modules/storage/STORAGE.md` sections 16.5-16.7, `vectors/IndexSchemas.scala` (the single source
of the immutable index settings), `docs/agent-runs/phase-08/bedrock-titan-verification.md` (tags
`[VB]` verified there, `[NF]` not found there), and the e301 dry-run report
`docs/agent-runs/phase-08/e301-dry-run-corpus-report.json` (offline embedder; the counts are real
corpus counts, the vectors are not semantic). Tags `[V9]`, `[V10]`, `[U]` as in STORAGE.md.

Files: `vectors.tf` (index settings), `variables.tf` (`production_index_dimension` now accepts
only `null` or `1024`; new `embedding_ingest_enabled`), new `embedding.tf` (the two Phase 8 roles),
`outputs.tf` (four new outputs); `iam.tf` changed only by work order I8-2 (human decision H8-7:
the Phase 7 loader's `WriteVectors` statement no longer names the five production indexes,
section 11.2). `main.tf`, `dynamodb.tf`, `versions.tf` and the whole `neptune-it` root are
unchanged.

### 11.1 Indexes

The five `aws_s3vectors_index.production` indexes, created only with
`production_index_dimension = 1024` (default `null`: none, and no Phase 8 role):

| Index | Dimension | Metric | Data type | Non-filterable keys (sorted, as `IndexSpec`) |
|---|---|---|---|---|
| `researcher-profile-v1` | 1024 | cosine | float32 | `chunkCount`, `evidenceCount`, `evidenceRef`, `ingestRunId`, `templateVersion`, `textHash`, `textS3Uri` |
| `collaboration-community-v1` | 1024 | cosine | float32 | the same 7 |
| `paper-abstract-v1` | 1024 | cosine | float32 | the same 7 plus `venueEdgeId` (8, sorted: after `textS3Uri`) |
| `collaboration-path-v1` | 1024 | cosine | float32 | the same 7 |
| `topic-institution-summary-v1` | 1024 | cosine | float32 | the same 7 |

Changes from Phase 7 (never created, so no migration): `embeddingModel` is now filterable
(every query filters on it, STORAGE.md section 16.7); `chunkCount` and `ingestRunId` are new
non-filterable keys. 1,024 is the default output dimension of `amazon.titan-embed-text-v2:0`
`[VB]`. **Every one of these settings is immutable.** A different model, dimension, metric or
non-filterable key set is a new index name (`-v2`: new `IndexSchemas` entry first, then a new
Terraform key), never an edit. Terraform plans such an edit as destroy and re-create, which deletes
the vectors. The validation on `production_index_dimension` rejects any value other than `1024`.
The vector bucket and the test index are unchanged. Of the Phase 7 roles, the runtime role is
unchanged (it gains its query grant on the five indexes when they exist), and the loader role no
longer has any grant on them except `GetIndex` on `<vector bucket ARN>/index/*` (H8-7, section
11.2).

### 11.2 IAM (`embedding.tf`)

Both roles trust only `trusted_principal_arns` (as in section 9.1; no account-root fallback). No
`*` action and no `*` resource. Neither role has any create, delete or administrative action on a
vector bucket, an index, a table, a bucket or an object.

| Role (exists when) | Statement | Actions | Resources |
|---|---|---|---|
| `scholarchain-it-embedding-ingest` (dimension set **and** `embedding_ingest_enabled = true`) | ReadGraphRun | `s3:GetObject` | `output/graph/*` (Phase 6 graph outputs read by the corpus builder) |
| | SemanticContextDocumentsAndManifests | `s3:GetObject`, `s3:PutObject` | `scholarchain/semantic-context/*` (summary and chunk documents, embedding manifest header, parts, `plan-rejected.jsonl`; put-if-absent) |
| | EmbeddingIngestReports | `s3:GetObject`, `s3:PutObject` | `scholarchain/reports/embedding-ingest/*` only (attempt reports) |
| | RunLedgerAndArtifactRegistry | `dynamodb:GetItem`, `PutItem`, `UpdateItem`, `Query` | `<prefix>-run-ledger`, `<prefix>-artifact-registry` |
| | IngestProductionIndexes | `s3vectors:GetIndex`, `GetVectors`, `PutVectors` | the five index ARNs |
| | EmbedWithTitanV2 | `bedrock:InvokeModel` | `arn:aws:bedrock:us-east-2::foundation-model/amazon.titan-embed-text-v2:0` |
| `scholarchain-it-semantic-retrieval-ro` (dimension set) | QueryProductionIndexes | `s3vectors:QueryVectors`, `GetVectors` | the five index ARNs |
| | ReadSemanticContextDocuments | `s3:GetObject` | `scholarchain/semantic-context/*` |
| | EmbedQueriesWithTitanV2 | `bedrock:InvokeModel` | the same model ARN |
| | ReadIndexBindings | `dynamodb:GetItem` | `<prefix>-artifact-registry` |

Notes for the reviewer and the human:

- **Conditional writes.** IAM has no condition key that requires a DynamoDB `ConditionExpression`,
  so `PutItem` and `UpdateItem` cannot be limited to conditional calls here; the repositories
  (RunLedger, ArtifactRegistry, IndexBindings) always send one. No `Scan`, `BatchWriteItem` or
  `DeleteItem`.
- **`GetIndex` [U].** That `GetIndex` is the action behind `describeIndex` is unverified
  (STORAGE.md section 14 item 26). It is granted on the five index ARNs only (not on
  `<bucket>/index/*` as for the Phase 7 loader); the indexes always exist while the ingest role
  does.
- **`ReadIndexBindings` goes beyond the work order's action list.** `SemanticRetrieval.checkBindings`
  (STORAGE.md section 16.7) reads the index-binding items of the ArtifactRegistry table at start;
  without `GetItem` that check fails. It is read-only, on one table.
- **No `s3:ListBucket` on either role.** S3 then answers a `GetObject` or `HeadObject` of an absent
  key with 403, not 404, so `MANIFEST_NOT_FOUND` (ingest) and `DOCUMENT_NOT_FOUND` (retrieval)
  surface as authorization errors. Both still stop or fail the call; nothing is silently skipped.
  If the human wants the not-found codes, the Phase 7 answer (section 9.1, review R-P7 m3) is an
  unconditioned `s3:ListBucket` on the base bucket, which exposes key names of the whole bucket.
  Not added (least privilege); a reviewed change can add it.
- **Phase 7 runtime role keeps its Phase 7 grant** (work order I8-1 item 4): it still has
  `QueryVectors`/`GetVectors` on the five indexes when they exist. The Phase 7 loader's grant on
  them was removed (next item).
- **Decision record: H8-7, 2026-11-24: removed** (review R-P8-2 N-MINOR-4; work order I8-2).
  The Phase 7 loader role (`iam.tf`, statement `WriteVectors`) no longer receives
  `s3vectors:PutVectors` and `s3vectors:GetVectors` on the five production index ARNs; the
  expression `[for i in aws_s3vectors_index.production : i.index_arn]` was dropped, and the
  statement grants both actions on `it_test` only. Reason: in Phase 8 only the ingest role writes
  these indexes, and the loader's only vector-write path, `StorageLoadMain load-vectors` (frozen
  `VectorLoader`), refuses every valid `--dimension` before any AWS call
  (`modules/storage/src/main/scala/scholarchain/storage/cli/StorageLoadMain.scala`, the
  `load-vectors` case of `checked`). Effect: the loader policy no longer changes when
  `production_index_dimension = 1024` is set (section 11.4, step 2), and a future loader vector
  path on a production index needs a new reviewed grant. Unchanged: the ingest and retrieval
  roles, the runtime role, the test index, the loader's `QueryTestIndex` and its `GetIndex`
  grant on `<vector bucket ARN>/index/*` (decided separately, R-P7 m4). Not verified by
  infra-engineer: that no other loader subcommand (`status` or `abandon-load --store s3-vectors`)
  calls `GetVectors` on a production index (storage-engineer's confirmation); if one does, it now
  fails with `AccessDenied`, which is a stop condition (section 11.5).
- **Voyage fallback** (H8-2) needs no AWS grant for the API call, but its key would come from
  Secrets Manager by ARN; no `secretsmanager:GetSecretValue` is granted. Adding it is a reviewed
  change naming the secret ARN.
- Session length: 3,600 s. The e301 corpus needs about 7,400 sequential `InvokeModel` calls (one
  text per call `[VB]`); if an attempt outlives the session, the next attempt resumes (STORAGE.md
  section 16.5).

### 11.3 Estimated cost of one bounded ingestion (about 8,000 vectors, 1,024 dimensions)

Basis: the e301 dry run planned and ingested **7,403** units (5 indexes: 5,483 researcher, 502
community, 542 paper, 50 path, 826 topic and institution), `inputChars` 8,647,589, 77 `PutVectors`
calls with 40,092,786 request bytes (storage's payload estimate, about 520 KB per call), 77
`GetVectors` calls, 7,403 summary documents of 41,234,463 bytes and manifest parts of 95,824,299
bytes. The column "about 8,000" scales these by 8,000 / 7,403 = 1.081. Titan takes one text per
call, so embedding calls equal units, not the dry run's 520 offline batches. **Every figure is an
estimate.** S3 Vectors prices are N. Virginia `[V10]`, not verified for us-east-2.

| Item | Quantity (about 8,000) | Unit price (status) | Estimate |
|---|---|---|---|
| S3 Vectors PUT | about 80 calls, about 43.3 MB; each call is above the 128 KB billing minimum, so the minimum does not bind (80 x 128 KB = 10.5 MB) | $0.20 per GB, 128 KB minimum per PUT `[V10]` | about $0.009 |
| S3 Vectors storage | about 43 MB (8,000 x (4,096 bytes of float32 + key and metadata)) | $0.06 per GB-month `[V10]` | about $0.003 per month |
| S3 Vectors `GetVectors` | about 80 calls (another 80 for one `--verify` run) | not found `[U]` | under $0.001 at the query price |
| S3 Vectors queries (smoke tests, then Phase 9) | assume 1,000 queries; largest index about 5,900 vectors | $2.50 per million calls; $0.004 per TB processed `[V10]` | about $0.003 |
| Titan Text Embeddings V2 input tokens | about 8,000 `InvokeModel` calls; about 9.35 M characters; tokens **not known** (Titan reports `inputTextTokenCount`): 2.3 M to 3.7 M at 4 to 2.5 characters per token (ASSUMPTION; the texts contain many hashed IDs), at most 9.35 M (one token per character) | **ASSUMPTION** $0.02 per million tokens ($0.00002 per 1,000); price `[NF]` in the archived pages, the human verifies it before approval | $0.05 to $0.08; at most $0.19 |
| S3 PUT requests (base bucket) | about 8,011: 8,000 documents, manifest header, 2 parts, `plan-rejected.jsonl`, `corpus-rejected.jsonl`, 4 attempt reports | ASSUMPTION $0.005 per 1,000 (S3 Standard) `[U]` | about $0.04 |
| S3 GET requests | under 2,000 (graph tables and manifests, manifest re-reads, smoke-test document fetches) | ASSUMPTION $0.0004 per 1,000 `[U]` | under $0.001 |
| S3 storage | about 0.15 GB (documents 45 MB, manifest parts 104 MB, reports) | ASSUMPTION $0.023 per GB-month `[U]` | about $0.004 per month |
| DynamoDB requests | about 300 writes (ledger header and transitions, 3 step writes per batch, registration, occupants, bindings) and a few hundred reads and queries | about $0.625 per million writes, $0.125 per million reads `[U]` (STORAGE.md section 11) | under $0.001 (under $0.01 at ten times) |
| IAM | 2 roles | free | $0 |
| **Total, one ingestion** | | | **about $0.11 to $0.14 expected; under $0.50 as a bound** (tokens = characters and every embedding and put repeated once) |
| **Keeping the data for Phase 9** | | | **about $0.01 per month** (vector and object storage) |

A rerun of the same manifest embeds and writes nothing that is already stored (skip-unchanged,
STORAGE.md section 16.5), and `--verify` makes zero embedding and put calls. A suggested cost cap
for the human's approval is $1.00; the cap is the human's decision. The real `inputTokens`,
`putRequestBytes` and call counts come from the attempt's load report (`costAndObjects`), which
the human compares with this table.

### 11.4 Human-only command sequence (after a recorded approval; never by an agent)

**Nothing in this sequence has been planned, applied or run by an agent.** Every step that
writes to AWS runs only after a recorded human approval under `docs/agent-runs/` that names the
account, Region us-east-2, these resources, the profile, the graph run, the cost cap and the
window. The live wiring of rag's `RagCorpusMain build-corpus` and `ingest` exists since rag
repair-02 (`modules/rag/RAG.md` section 12.1); it is built and tested offline with fakes only and
has never run against AWS (H8-5). Preconditions: `base` applied (section 3.2); the e301 graph
outputs present under `output/graph/`; the human decision of section 11.2 (Phase 7 loader grants)
recorded.

1. Read-only checks (agents may run them too):

```bash
aws bedrock get-foundation-model --model-identifier amazon.titan-embed-text-v2:0 --region us-east-2   # modelLifecycle ACTIVE; whether model access must be enabled in the account is [U]: check in the Bedrock console
aws s3vectors list-indexes --vector-bucket-name scholarchain-it-vectors --region us-east-2            # none of the five yet (an error if the bucket does not exist yet; CLI flag names [U])
aws s3 ls s3://<bucket_name>/output/graph/                                                           # the e301 graph run is present
```

   Also confirm the Titan price for us-east-2 on the Bedrock pricing page (section 11.3 uses an
   assumption).

2. Plan (from the state the stack is in):

```bash
cd infra/terraform/storage-it
terraform init                                   # hashicorp/aws 6.73.0 against the lock file
terraform plan -out=storage-it-p8.tfplan \
  -var 'trusted_principal_arns=["arn:aws:iam::<account>:role/<your role>"]' \
  -var production_index_dimension=1024 \
  -var embedding_ingest_enabled=true
terraform show -no-color storage-it-p8.tfplan > storage-it-p8.plan.txt
shasum -a 256 storage-it-p8.tfplan               # record this checksum with the approval
```

   Expected (derived by reading the configuration after H8-7, not observed; no plan has been
   run): **`Plan: 21 to add, 0 to change, 0 to destroy.`** from an empty stack (the 12 of
   section 9.3, 5 indexes, 2 roles, 2 role policies), or **`Plan: 9 to add, 1 to change, 0 to
   destroy.`** when the Phase 7 stack is already applied (5 indexes, 2 roles, 2 role policies;
   the 1 change is the in-place update of the Phase 7 runtime policy, which gains the
   `QueryProductionIndexes` statement on the five index ARNs). The Phase 7 loader policy must show
   no change (H8-7, section 11.2); a loader policy update is a stop condition. Review: each index has
   `dimension = 1024`, `distance_metric = "cosine"`, `data_type = "float32"` and exactly the
   non-filterable keys of section 11.1; both new policies match section 11.2 exactly; the Bedrock
   resource is the one model ARN; trust names only your principals; no `"*"`.

3. Apply, after recording the approval and the checksum under `docs/agent-runs/`:

```bash
shasum -a 256 storage-it-p8.tfplan               # must equal the recorded checksum
terraform apply storage-it-p8.tfplan
terraform output                                 # embedding_ingest_role_arn, semantic_retrieval_role_arn, production_index_arns
```

4. Ingest configuration (private, never committed). Copy
   `modules/rag/src/main/resources/scholarchain/rag/rag-ingest.example.conf` to a private path
   outside the repository and fill it from `terraform output`: `region = "us-east-2"`,
   `store-root` = output `store_root`, `vectors.bucket` = `vector_bucket_name`,
   `dynamodb.registry-table` and `dynamodb.ledger-table` = the artifact-registry and run-ledger
   names of `table_names`. Keep the five index names, `provider = "bedrock"` and the Bedrock
   `descriptor-version` as in the example (both are checked at load). Replace every placeholder
   price with the value the human verified, and label it `VERIFIED` with its source; a price left
   `ASSUMPTION` stays labelled so in the load report. The file holds no secret and no profile
   (the profile is `--profile`; a Voyage key is only the **name** of an environment variable,
   `voyage.api-key-env`). `RagIngestConfig` refuses secret-like keys, an `offline-test` provider,
   and index names that differ from `IndexSchemas`.

5. Ingestion, with the CLI as built (`modules/rag/RAG.md` section 12.1;
   `modules/rag/src/main/scala/scholarchain/rag/cli/RagCorpusMain.scala`, the usage comment). Use
   a named profile that assumes `embedding_ingest_role_arn`. Every run ID is a new `run1:` ID
   chosen by the human and recorded with the approval; `--confirm-run` must equal the graph run
   (`run1:5a1e3c00-0000-4000-8000-00000000e301` for e301), and storage repeats that check against
   the manifest header.

```bash
G=run1:5a1e3c00-0000-4000-8000-00000000e301      # the e301 graph run
# (a) build the corpus and write the work-unit manifest (reads output/graph/, writes semantic-context/)
sbt -batch "rag/runMain scholarchain.rag.cli.RagCorpusMain build-corpus \
  --config <private rag-ingest.conf> \
  --graph-root <output graph_root, s3a://<bucket_name>/output/graph> --graph-run $G \
  --run-id run1:<new corpus run> --ingest-run run1:<new ingest run> \
  --store-root <output store_root, s3://<bucket_name>/scholarchain; must equal the config> \
  --profile <ingest profile> --confirm-run $G"
# prints JSON: plannedUnits, planRejected, titanTokenBoundRejected, buildRejected, manifestUri, manifestSha256
# (b) ingest (Titan V2, one text per call); one new --attempt-run per attempt; a rerun resumes
sbt -batch "rag/runMain scholarchain.rag.cli.RagCorpusMain ingest \
  --config <private rag-ingest.conf> --manifest <manifestUri printed by (a)> \
  --attempt-run run1:<new attempt run> --provider bedrock \
  --profile <ingest profile> --confirm-run $G"
# (c) verify: every unit SKIPPED_UNCHANGED, zero embedding and put calls (a new attempt run ID)
sbt -batch "rag/runMain scholarchain.rag.cli.RagCorpusMain ingest \
  --config <private rag-ingest.conf> --manifest <manifestUri printed by (a)> \
  --attempt-run run1:<new attempt run> --verify --provider bedrock \
  --profile <ingest profile> --confirm-run $G"
```

   Exit codes: 0 success, 1 failure (the report says why), 2 refusal or usage error. The CLI
   refuses, before any AWS call, a missing `--config`, `--profile`, `--ingest-run` (build-corpus)
   or `--attempt-run` (ingest); a `--confirm-run` that is not the graph run
   (`CONFIRM_RUN_MISMATCH`); a `--store-root` that differs from the configured one
   (`STORE_ROOT_MISMATCH`); a `--provider` other than `bedrock` or `voyage`, or one that differs
   from the configured provider (`PROVIDER_MISMATCH`). The approved fallback is
   `--provider voyage` with a configuration whose provider and descriptor are Voyage's (H8-2; no
   Voyage grant or secret ARN exists in this Terraform, section 11.2). `runMain` runs inside the
   sbt JVM, so the `awsIsolationEnv` of forked test JVMs does not apply to it; it uses the named
   profile and the configured Region, with SDK retries off. Record `plannedUnits`, the manifest
   URI and SHA-256, and each attempt's load report (`costAndObjects`) under `docs/agent-runs/`,
   and compare them with sections 11.3 and 11.5. One manifest holds at most
   `bounds.max-units-per-run` units; for a larger corpus, `build-corpus` takes `--shard i/n`
   (RAG.md section 12.3, N-MINOR-2: one `build-corpus` per shard, each with its own
   `--ingest-run`, then one `ingest` per shard manifest). `build-corpus` also writes
   `corpus-rejected.jsonl` beside the manifest (`…/ingest=run-<i>/corpus-rejected.jsonl`,
   put-if-absent, before the plan; the units and records dropped before planning; RAG.md section
   12.3, N-MINOR-5); record its `sha256` from the report's `corpusRejected`. `ingest` refuses a
   `--manifest` whose bucket differs from the configured `store-root` or whose key is not under
   its prefix (`STORE_ROOT_MISMATCH`, RAG.md section 12.3, N-NIT-3).

6. Live suites (optional smoke and latency evidence; tagged `RequiresAws`; never part of
   `sbt check`). Retrieval uses a profile that assumes `semantic_retrieval_role_arn`. Each suite
   reads only these environment variables and skips when they are unset
   (`modules/rag/src/test/scala/scholarchain/rag/live/LiveSuites.scala`):

   | Suite | Environment variables |
   |---|---|
   | `scholarchain.rag.live.TitanLiveIT` (one `InvokeModel`: 1,024 values, unit norm, token count) | `SCHOLARCHAIN_LIVE_AWS_PROFILE`, `SCHOLARCHAIN_LIVE_AWS_REGION` (`us-east-2`) |
   | `scholarchain.rag.live.RetrievalLiveIT` (named smoke queries, at most 20; p50/p95 of embedding and search millis over at most 20 samples per index, never asserted; verified pointer fetch) | `SCHOLARCHAIN_LIVE_AWS_PROFILE`, `SCHOLARCHAIN_LIVE_AWS_REGION`, `SCHOLARCHAIN_LIVE_RAG_CONFIG` (path of the private configuration of step 4), `SCHOLARCHAIN_LIVE_GRAPH_RUN` (`$G`), `SCHOLARCHAIN_LIVE_SMOKE_FILE` (JSON lines `{"name", "text", "index", "expected", "windowLabel"?}`), optional `SCHOLARCHAIN_LIVE_RESULTS_DIR` |
   | `scholarchain.rag.live.VoyageLiveIT` (fallback only) | `SCHOLARCHAIN_LIVE_VOYAGE_KEY_ENV` (the **name** of the variable that holds the key) |

   **Run path (human decision H8-6, build B8-2):** the sbt command `awsIntegrationTest`
   (`project/AwsIntegrationTest.scala`), with the same opt-in, refusal and environment rules as in
   section 9.3. `sbt check`, `test` and `rag/testOnly` still exclude the tag and keep
   `awsIsolationEnv`, so they never call AWS. Every live run needs a recorded human approval.
   Start with the dry run, then one suite at a time, and only after the Phase 7 storage suites
   (section 9.3) and the ingestion (step 5):

```bash
sbt -batch "awsIntegrationTest --dry-run rag"      # offline: lists the suites, no opt-in needed
SCHOLARCHAIN_AWS_IT=1 \
SCHOLARCHAIN_AWS_IT_PROFILE=<named profile that assumes semantic_retrieval_role_arn> \
SCHOLARCHAIN_AWS_IT_REGION=us-east-2 \
sbt -batch "awsIntegrationTest rag TitanLiveIT"    # one InvokeModel first
SCHOLARCHAIN_AWS_IT=1 \
SCHOLARCHAIN_AWS_IT_PROFILE=<the same retrieval profile> \
SCHOLARCHAIN_AWS_IT_REGION=us-east-2 \
SCHOLARCHAIN_LIVE_RAG_CONFIG=<private configuration of step 4> \
SCHOLARCHAIN_LIVE_GRAPH_RUN=$G \
SCHOLARCHAIN_LIVE_SMOKE_FILE=<smoke queries file> \
sbt -batch "awsIntegrationTest rag RetrievalLiveIT"
```

   The command sets `SCHOLARCHAIN_LIVE_AWS_PROFILE` and `SCHOLARCHAIN_LIVE_AWS_REGION` (and
   `AWS_PROFILE`, `AWS_REGION`) from `SCHOLARCHAIN_AWS_IT_PROFILE` and
   `SCHOLARCHAIN_AWS_IT_REGION`; the other variables in the table are inherited unchanged. One run
   uses one profile, so run the storage suites (loader profile) and the rag suites (retrieval
   profile) as separate commands. `VOYAGE_API_KEY` stays blank in the forked JVM: for
   `VoyageLiveIT` (fallback only, a billable Voyage API call), put the key in a variable with
   another name and pass that name in `SCHOLARCHAIN_LIVE_VOYAGE_KEY_ENV`. Without a project or
   suite argument the command also selects `VoyageLiveIT`, so always name the suites.

### 11.5 Stop conditions

Stop, record what happened under `docs/agent-runs/`, and do not continue without a new decision,
if any of these occurs:

- The plan shows any destroy or replace (`-/+`) of an `aws_s3vectors_index`, the vector bucket or
  a table, or any add count other than those in step 2. **Every later plan of this root must pass
  `-var production_index_dimension=1024`; a plan without it destroys the five indexes and their
  vectors.**
- `describeIndex` reports `INDEX_SPEC_MISMATCH` or `INDEX_MODEL_MISMATCH`, or the ingest ends
  `FAIL_FAST`, `DEAD_LETTERED`, `UNITS_REJECTED` or `EMBEDDER_MISMATCH`.
- Any authorization error (`AccessDenied`) from S3, DynamoDB, S3 Vectors or Bedrock: fix the
  Terraform through a reviewed change, never by hand.
- Bedrock throttling that persists past the retry policy (quota 6,000 requests per minute `[VB]`).
- `unitsPlanned` differs from the corpus report's count without a stated reason (H8-1: no filler),
  or `embedCalls` exceeds 1.1 times the units to embed.
- Reported `inputTokens` above 9.35 million, or the load report's cost estimate, or Billing, above
  the approved cap.
- The approved window ends.

### 11.6 Teardown

After the ingestion, remove only the ingest role and keep everything Phase 9 reads:

```bash
cd infra/terraform/storage-it
terraform plan -out=storage-it-p8-end.tfplan \
  -var 'trusted_principal_arns=["arn:aws:iam::<account>:role/<your role>"]' \
  -var production_index_dimension=1024 \
  -var embedding_ingest_enabled=false
# expect: Plan: 0 to add, 0 to change, 2 to destroy (the ingest role and its policy); nothing else
shasum -a 256 storage-it-p8-end.tfplan
terraform apply storage-it-p8-end.tfplan
```

**Keep for Phase 9:** the vector bucket and the five indexes (the vectors), the
`<prefix>-artifact-registry` table (ingest-run registrations and index bindings, which retrieval
checks) and `<prefix>-run-ledger` (the ingest records), the `scholarchain/semantic-context/`
objects (documents and manifests, which every `textS3Uri` points to), the
`scholarchain/reports/embedding-ingest/` reports (evidence), and the retrieval role. Cost while
kept: about $0.01 per month (section 11.3).

**Full teardown** (after Phase 9, or when the human decides): destroy `neptune-it` first if it
exists, then follow section 9.4 with `-var production_index_dimension=1024` in the destroy plan
(expect 19 to destroy, 21 if the ingest role still exists). Destroying the indexes deletes the
vectors; re-ingesting costs about one ingestion (section 11.3). The objects under
`scholarchain/semantic-context/` and `scholarchain/reports/embedding-ingest/` in the base bucket
are not managed by this root; deleting them is the human's data deletion, with its own recorded
approval. Read-only checks afterwards: those of section 9.4, plus

```bash
aws iam get-role --role-name scholarchain-it-embedding-ingest                 # NoSuchEntity
aws iam get-role --role-name scholarchain-it-semantic-retrieval-ro            # NoSuchEntity (full teardown)
```

## 12. Phase 12 foundation (root `foundation`, module `naming`, environment files)

Authority: work order I12-1 item 1; decisions H12-A2, A3, A16
(`docs/agent-runs/phase-12/decision-register.md`). **Nothing in sections 12 and 13 has been
planned, applied or deployed. No AWS request of any kind was made to write them.** The agent had
no documentation server in this session, so every AWS documentation fact in sections 12 and 13
is `[U]` (from general knowledge, not re-read). Each one names the page to check.

### 12.1 Pins, tags, naming

- The pins are unchanged (H12-A3): Terraform `= 1.17.0` and `hashicorp/aws = 6.73.0` in every
  new root. The lock files are byte-identical copies of the `base` lock file (section 5).
- Required tags (I12-1 item 1) through provider `default_tags` in every Phase 12 root:
  `project=scholarchain`, `environment=<var.environment>` (default `course`),
  `stack=<root>`, `phase=phase-12`, `cost-guard=<var.cost_guard>` (default
  `destroy-after-course`), and `owner-role=infra-engineer` (the agent role that owns the
  Terraform). `storage-it` and `neptune-it` gained the two keys they lacked (`environment =
  integration-test`, `owner-role`), an additive change in roots without state. Their `phase-07`
  and `destroy-after-test` values stay.
- **`base` and `emr-run` keep their single `project` tag.** Adding the other five keys to `base`
  is an in-place tag update of every live `base` resource. It forces no replacement, but it puts
  about 20 updates into the drift-check plan. Prefer no change to `base` (I12-1). This is human
  decision HD-3 (section 13.11). `emr-run` is extended by I12-2.
- `modules/naming` is a module with no provider and no resources. It is the single source of the
  names that more than one root needs before the named resource exists: the ECR repository, the
  ECS cluster, services and families, the log groups, the secret, the state machine, the Cloud
  Map names, and the route table of SERVICES.md section 2. `identity` computes its policy ARNs
  from it. The I12-2 roots must take the same names from it.

### 12.2 Budget and cost-allocation tags

- `foundation` creates one `aws_budgets_budget` **only with `budget_enabled = true`** (default
  false, H12-A16). There is no duplicate budget until the human has checked the account's existing
  budgets in an approved read-only session (`aws budgets describe-budgets --account-id <id>`;
  section 2 mentions a $25 monthly account budget from Phase 6 report I1).
- Defaults: $25, `ANNUALLY` from `budget_period_start` (so earlier project spend counts; H12-A16
  "including previous and future spend"), actual-spend alerts at 40/60/80/100 %, and a forecast
  alert at 100 %. All costs of the account are counted unless `budget_filter_by_project_tag =
  true`. **A budget alerts. It never caps or stops spending.**
- The notification addresses come only from an uncommitted variable file
  (`budget_notification_emails`, `sensitive = true`, so plans print `(sensitive value)`).
- **Cost-allocation tag activation is an account-level Billing setting, and a human action.** In
  the Billing console, go to Cost allocation tags and activate `project` (and optionally
  `environment`, `stack` and `cost-guard`). The tags appear there only after a tagged resource has
  reported usage, and filtering starts only from activation on [U]. The agent does not run the
  CLI equivalent, because it is a mutating Billing call.

### 12.3 Cost of the foundation

`foundation` with defaults creates nothing ($0). The AWS Budgets price is `[U]`, not looked up:
the human checks the AWS Budgets pricing page before enabling it.

### 12.4 Environment variable files

`environments/course.tfvars.example` holds every non-secret variable of the Phase 12 roots. Every
billable flag is at its safe default. Copy it to a private path **outside** the repository (the
repository `.gitignore` ignores only `emr-run`'s `run.auto.tfvars`, so a copy inside the
repository could be committed) and pass it with `-var-file`. Only the variables declared by every
Phase 12 root are active in it, so plans give no undeclared-variable warnings. Root-specific values
are commented. A gitignore rule for private `*.tfvars` is a suggestion for build-engineer
(section 13.11, HD-6).

## 13. Phase 12 network and identity (roots `network`, `identity`)

### 13.1 `network`: what it creates

Defaults (no hourly charge): **25 resources.**

| Resource | Count | Notes |
|---|---|---|
| `aws_subnet.app` | 2 | `10.42.32.0/24` (us-east-2a) and `10.42.33.0/24` (us-east-2b). Private: no public IP. ECS tasks, the VPC link and the interface endpoints go here. |
| `aws_subnet.data` | 2 | `10.42.48.0/24`, `10.42.49.0/24`, for the production Neptune subnet group (I12-2) |
| `aws_route_table.private` + 4 associations | 5 | Local route plus the two gateway-endpoint routes only. No internet gateway route, no NAT gateway (H12-A6). |
| `aws_vpc_endpoint.s3_gateway` | 1 | Policy: the base run bucket (Get/Put/List/Location) and the ECR layer bucket `prod-us-east-2-starport-layer-bucket` (GetObject) [U] |
| `aws_vpc_endpoint.dynamodb_gateway` | 1 | Policy: GetItem, PutItem, UpdateItem, Query, DescribeTable on `table/scholarchain-*` of this account |
| `aws_security_group` | 5 | `ingress-link`, `services`, `endpoints`, `neptune-client`, `neptune` |
| security-group rules | 9 | Section 13.2. No CIDR anywhere. |

`interface_endpoints_enabled = true` adds one `aws_vpc_endpoint.interface` per entry of
`interface_endpoint_services` (6 by default), with network interfaces in
`interface_endpoint_az_count` application subnets (default 1). `ingress_enabled = true` adds 23:
1 Cloud Map namespace, 5 Cloud Map services, 1 access-log group, 1 HTTP API, 1 VPC link,
5 integrations, 8 routes and 1 stage.

`base` is read, not changed. The VPC is found from the base public subnet, as `neptune-it`
does. A precondition stops the plan if the VPC CIDR is not `10.42.0.0/16`.

### 13.2 CIDR plan and subnet choice

| Block | Use | Root |
|---|---|---|
| `10.42.0.0/24` | public subnet (EMR) | `base`, live |
| `10.42.16.0/24`, `10.42.17.0/24` | Neptune IT private subnets | `neptune-it`, never applied |
| `10.42.32.0/24`, `10.42.33.0/24` | application subnets | `network` |
| `10.42.48.0/24`, `10.42.49.0/24` | data subnets | `network` |

The validations keep `network` inside `10.42.32.0-10.42.63.255` and forbid a block shared
between the app and data lists. **Choice: new production data subnets, not the `neptune-it`
ones.** `neptune-it` is a disposable IT root (`destroy-after-test`): its teardown would remove
anything placed in its subnets, and H12-A10 keeps IT and production separate. No block overlaps
another, so there is no overlapping duplicate. `neptune-it` keeps its own route table and S3
gateway endpoint. No public subnet is added: the HTTP API is a regional AWS endpoint, and its VPC
link interfaces sit in the private application subnets.

Security-group chain (every rule references a group or an AWS prefix list):

| Group | Inbound | Outbound |
|---|---|---|
| `ingress-link` (VPC link ENIs) | none | TCP 8080 to `services` |
| `services` (ECS tasks) | TCP 8080 from `ingress-link` | TCP 443 to `endpoints`; TCP 443 to the S3 and DynamoDB prefix lists |
| `endpoints` (interface endpoints) | TCP 443 from `services` | none |
| `neptune-client` (ECS tasks join it too) | none | TCP 8182 to `neptune` |
| `neptune` (production cluster, I12-2) | TCP 8182 from `neptune-client` | TCP 443 to the S3 prefix list (bulk loader) |

### 13.3 Runtime dependencies and controlled egress (H12-A6)

There is no NAT gateway, so a private task reaches an AWS service only through an endpoint.
"Endpoint in us-east-2" below is `[U]` for every interface endpoint: the agent could not read
the documentation in this session. The plan verifies each one, because `network` looks up every
enabled interface endpoint service (`data.aws_vpc_endpoint_service`). If a service has no
endpoint in us-east-2, the plan fails at that lookup, before anything is created.

| Dependency (used by) | Path from the private subnets | VPC endpoint in us-east-2? | Citation to check |
|---|---|---|---|
| S3: semantic context, evidence bundles, graph tables (task roles); ECR image layers (Fargate pull) | gateway endpoint `com.amazonaws.us-east-2.s3` | **yes** (evidence: the live `base` root has an S3 gateway endpoint in us-east-2, section 1, applied in Phase 6) | Amazon VPC User Guide, "Gateway endpoints for Amazon S3" |
| DynamoDB: QuerySession, EvidenceBundle, caches, registry (task roles) | gateway endpoint `com.amazonaws.us-east-2.dynamodb` | [U] (expected yes) | Amazon VPC User Guide, "Gateway endpoints for Amazon DynamoDB" |
| ECR API: registry auth (Fargate pull) | interface `ecr.api` | [U] (expected yes) | Amazon ECR User Guide, "Amazon ECR interface VPC endpoints (AWS PrivateLink)" |
| ECR Docker registry: image manifests (Fargate pull) | interface `ecr.dkr` | [U] (expected yes) | same page; it also names the S3 layer bucket the gateway policy allows |
| CloudWatch Logs: awslogs driver (execution role) | interface `logs` | [U] (expected yes) | CloudWatch Logs User Guide, "Using CloudWatch Logs with interface VPC endpoints" |
| Secrets Manager: injection of `SCHOLARCHAIN_API_KEY_HASHES` at task start (execution role) | interface `secretsmanager` | [U] (expected yes) | Secrets Manager User Guide, "Using an AWS Secrets Manager VPC endpoint"; ECS Developer Guide, Fargate platform 1.4.0 networking for secrets and image pull through the task ENI [U] |
| S3 Vectors: QueryVectors, GetVectors (query-api, query-worker) | interface `s3vectors` | **[U] (unknown; escalated, C1)** | S3 User Guide, S3 Vectors, "AWS PrivateLink" section, if one exists |
| Bedrock runtime: InvokeModel for the generation model and Titan query embeddings (query-api, query-worker; gated) | interface `bedrock-runtime` | [U] (expected yes) | Bedrock User Guide, "Use interface VPC endpoints (AWS PrivateLink)" |
| Neptune: openCypher reads (query-api, query-worker, graph-api) | inside the VPC, data subnets, TCP 8182 | not needed | — |
| STS | not needed: task credentials come from the ECS container credential endpoint, and no code calls AssumeRole [U] | `sts` allowed in the variable, off | ECS Developer Guide, "Task IAM role" |
| ECS control plane for Fargate tasks | not needed for Fargate [U] (the `ecs`, `ecs-agent` and `ecs-telemetry` endpoints are for the EC2 launch type) | — | ECS Developer Guide, "Amazon ECS interface VPC endpoints" |
| SQS, Step Functions, CloudWatch metrics | not used by any implemented service code (SQS integration is SWO-3) | `sqs`, `states` and `monitoring` allowed, off | — |
| Voyage embedding fallback (H8-2, non-AWS) | **no path**: there is no NAT and no internet route | none possible | escalated, C10 |

**Private DNS of the interface endpoints is VPC-wide (review R-P12-1 m2; HD-17).** The interface
endpoints set `private_dns_enabled = true` (`network/endpoints.tf`). Private DNS applies to the
whole `base` VPC [U], not only to the application subnets: while the endpoints exist, the public
names of `logs`, `secretsmanager`, `ecr.api`, `ecr.dkr`, `bedrock-runtime` and `s3vectors` (and
`sts` or `monitoring` if they are added) resolve to the endpoint addresses from the live EMR public
subnet and the `neptune-it` subnets too. The `endpoints` security group admits TCP 443 only from
the `services` group (section 13.2), so any non-ECS caller of those services in the VPC (an EMR
node, a `neptune-it` client) would have its connection dropped instead of reaching the public
endpoint. Whether a default EMR cluster calls any of them is [U]. **Operating rule: enable
`interface_endpoints_enabled` only for an approved runtime window, never while an EMR run is
active** (and destroy `emr-run` before a runtime window starts). No rule admits the EMR groups;
whether to keep this documented rule or admit the EMR groups in a reviewed `network` change is
HD-17 (section 16).

### 13.4 Interface endpoint cost (`[U]`, not from the Pricing API or a documentation read)

From general knowledge, to be verified by the human on the AWS PrivateLink pricing page: about
$0.01 per endpoint per AZ per hour, plus about $0.01 per GB processed, in us-east-2. With the 6
default endpoints in 1 AZ, that is about $0.06 per hour (about $1.44 per day). In 2 AZs it is
about $0.12 per hour. **A forgotten enabled set costs about $43 per month in 1 AZ, above the $25
project budget.** So `interface_endpoints_enabled` defaults to false, and it is enabled only for
an approved runtime window, together with ECS desired counts above 0 (I12-2). Without it, no ECS
task can pull its image or read its secret. That is safe: the task fails to start and costs
nothing.

### 13.5 Ingress: API Gateway HTTP API, VPC link and Cloud Map (H12-A5)

Built (behind `ingress_enabled`, default false):

1. A Cloud Map private DNS namespace `<environment>.scholarchain.internal` in the base VPC,
   with one Cloud Map service per routed role: `query-api`, `jobs-api`, `evidence-api`,
   `graph-api`, `explain-api`. Records are SRV (TTL 10 s, multivalue), with a custom health
   check, so ECS reports task health. The I12-2 ECS services register into them through
   `service_registries` (container name and port 8080).
2. A VPC link (HTTP API type) in the two application subnets, in the `ingress-link` group.
3. One `HTTP_PROXY` private integration per routed role (`connection_type = VPC_LINK`,
   `integration_uri` = the Cloud Map service ARN, payload format 1.0, timeout 30 s).
4. One explicit route per public route of SERVICES.md section 2 (8 routes; `modules/naming`
   `public_routes`). There is **no `$default` route and no `{proxy+}` route.** `/metrics`,
   `/healthz`, `/readyz` and unknown paths therefore get API Gateway's own 404 and never reach a
   service. `/metrics` is not publicly routed (H12-A15).
5. A `$default` stage with auto-deploy and throttling (rate 10/s, burst 20), and an access log of
   `$context` fields only. No header is logged, so an `Authorization` value is never logged.

| Requirement | Design | Status |
|---|---|---|
| The HTTP API VPC link integrates with Cloud Map for ECS | Private integration whose URI is a Cloud Map service ARN; API Gateway discovers healthy instances itself | [U], from general knowledge (API Gateway Developer Guide, "Working with private integrations for HTTP APIs"; ECS Developer Guide, "Service discovery"). **Not verified from documentation in this session (C5).** |
| Routes map to the six services | 8 routes to 5 roles; `query-worker` has no route (it only polls jobs) | done in code |
| Bearer authentication preserved | Routes use `authorization_type = NONE`. The services authenticate every request themselves (SERVICES.md section 5). The proxy integration forwards the request headers, `Authorization` included, unchanged | [U] (C6) |
| Path parameters with `%2F` | SERVICES.md section 2 requires the raw, percent-encoded path. DOI work IDs contain `/` (`w1:doi:10.5555%2Ffixture-1`) | **[U] (C3)**: whether HTTP API matches `{nodeId}` on an encoded `%2F` and forwards it unchanged |
| Pricing | HTTP API: per million requests. VPC link for HTTP APIs: no extra charge. Cloud Map: the private DNS namespace's Route 53 private hosted zone (monthly), plus DNS queries and discovery calls. Access-log ingestion and storage (CloudWatch Logs). | **All [U]**: verify on the API Gateway, Cloud Map, Route 53 and CloudWatch pricing pages. The idle cost is expected to be the hosted zone only (about $0.50 per month [U]). |

Because the documentation verification required by I12-1 could not be performed in this session,
**ingress stays off by default, and H12-A5 is not yet confirmed.** See C3-C6 in section 13.7.

### 13.6 Identity: what it creates (19 resources, no hourly charge)

| Resource | Count | Notes |
|---|---|---|
| `aws_secretsmanager_secret.api_key_hashes` | 1 | `scholarchain/<env>/services/api-key-hashes`. **The container only: no value, no version, no `aws_secretsmanager_secret_version`.** AWS managed key `aws/secretsmanager`. Recovery window 7 days. |
| `aws_iam_role.task_execution` + inline policy | 2 | Shared by the six task definitions |
| `aws_iam_role.task` + inline policy | 12 | One per service role |
| `aws_iam_role.step_functions` + inline policy | 2 | Bounded pipeline state machine (I12-2) |
| `aws_iam_role.deployment` + inline policy | 2 | deploy.sh and rollback.sh (I12-3) |

Reused, not duplicated: the EMR service role, instance role and instance profile (`base`, whose
ARNs are passed through as outputs) and the storage loader roles (`storage-it`).

### 13.7 Unresolved connectivity items (for escalation, H12-A6)

| ID | Item | Effect if unresolved | Options for the human |
|---|---|---|---|
| C1 | S3 Vectors interface endpoint in us-east-2 [U] | Semantic retrieval fails from private subnets (plan fails at the endpoint lookup when enabled) | (a) confirm and keep; (b) drop `s3vectors` from the list and run without semantic retrieval; (c) a NAT gateway (hourly cost [U], rejected by default by H12-A6) |
| C2 | Bedrock model availability: the Claude Haiku 4.5 model ID, and whether us-east-2 needs a cross-Region inference profile [U] | No live synthesis. The model grant stays off (`model_invoke_enabled = false`). | Human approves the model ARNs and budget; the grant lists the profile ARN and the foundation-model ARN in every destination Region |
| C3 | `%2F` inside path parameters through the HTTP API (match and forward) [U] | Graph, evidence and explain requests for IDs that contain `/` (DOI work IDs) may 404 at the gateway or reach the service decoded | Verify with a smoke test before relying on it. If it fails, this is a service-engineer contract decision (escalate), not an infrastructure workaround. |
| C4 | Integration timeout maximum 30 s [U] equals `query.sync-timeout-ms` 30 s | A synchronous query that uses its whole deadline gets the gateway's 503/504 instead of the service's typed 504 | service-engineer sets a deployed `sync-timeout-ms` below 30 s (for example 25 s), or clients use the asynchronous mode |
| C5 | HTTP API private integration with Cloud Map SRV records registered by ECS [U] | Ingress does not reach the tasks | Verify from documentation and with the first approved smoke test |
| C6 | `Authorization` forwarded unchanged without an authorizer [U] | Every authenticated route answers 401 | Verify with the smoke test (an authenticated GET) |
| C7 | HTTP API access logging needs no account-level CloudWatch role (unlike REST APIs) [U] | Stage creation fails at apply | Verify from documentation; else add the documented permission in a reviewed change |
| C8 | The ECR layer bucket name `prod-us-east-2-starport-layer-bucket` in the S3 gateway policy [U] | Image pull fails (the task does not start) | Verify from the ECR PrivateLink page |
| C9 | The services' `aws` backend is not wired (SWO-1) | No live runtime regardless of network | SWO-1 (service-engineer, Phase 13) |
| C10 | No egress to non-AWS endpoints (the Voyage fallback, H8-2) | The fallback is unusable in the deployment | Accept Bedrock-only, or approve a NAT gateway |

### 13.8 Security checklist (Phase 12 extension; no scanner installed)

| Check | Where | Result (by reading the code; no plan run) |
|---|---|---|
| No `0.0.0.0/0` ingress or egress | `network/security-groups.tf` | Every rule uses `referenced_security_group_id` or `prefix_list_id`; there is no `cidr_ipv4` or `cidr_ipv6` |
| No NAT gateway, no IGW route on private subnets | `network/subnets.tf` | None declared; `map_public_ip_on_launch = false` |
| `/metrics` not public | `network/ingress.tf`, `modules/naming` | Explicit routes only; no `$default` or greedy route |
| No secret value | `identity/api-key-secret.tf` | Secret container only; no version resource; no value variable |
| Secrets referenced by ARN | `identity/runtime-roles.tf` | `GetSecretValue` on the one secret ARN |
| Personal data out of plans | `foundation/variables.tf` | `budget_notification_emails` is `sensitive` |
| Least-privilege IAM | `identity/*.tf`, section 13.9 | No `*` action. `*` resource only for `ecr:GetAuthorizationToken` (x2), `ecs:DescribeTaskDefinition`, `ecs:ListTasks` (with an `ecs:cluster` condition), `ec2:DescribeVpcEndpoints` (deployment role, read-only, for the deploy.sh endpoint check; IR12-3, review R-P12-1 M1) and the Step Functions log-delivery actions, none of which supports resource-level permissions [U]. The Step Functions role has `elasticmapreduce:DescribeStep` only. |
| Confused-deputy protection | ECS and Step Functions trust policies | `aws:SourceAccount` plus `aws:SourceArn` |
| Deployment role separate from runtime | `identity/pipeline-deploy-roles.tf` | Trusts only `trusted_principal_arns` (no account root); no data, secret, model, IAM, `RegisterTaskDefinition`, `iam:PassRole`, `ecs:TagResource` or `ecs:ListTagsForResource` access (HD-16, decided H12-E3) |
| No customer-managed KMS key | all Phase 12 roots | None; AWS-managed encryption (H12-A7) |
| Endpoint policies | `network/endpoints.tf` | S3 and DynamoDB gateway policies restricted; interface endpoints keep the default policy (access is limited by IAM and the endpoints group), a possible later hardening |
| Bounded defaults | all Phase 12 roots | Budget, interface endpoints, ingress, model grant, Neptune grant: all off |

### 13.9 IAM grants (identity) and their sources

Task roles. ARNs are computed from names: tables `<table_prefix>-<suffix>` (default null, which
means `module.naming.table_prefix` = `scholarchain-<environment>`, the `data` root's tables; the
suffixes come from `module.naming.table_suffixes`), the vector bucket (default null, which means
`module.naming.vector_bucket_name` = `scholarchain-<environment>-vectors`) with its five indexes,
and the base bucket prefixes under `store_root_prefix` and `graph_root_prefix` (IR12-3, I12-4
items 1-6).

| Role | Statement | Actions | Resources | Condition |
|---|---|---|---|---|
| query-api, query-worker | QuerySessionReadWrite | GetItem, PutItem, UpdateItem, Query | `-query-session` | LeadingKeys `run1:*`, `AUDIT#*`, `JOB#*`, `JOBQ#*`, `IDEMPOTENCY#*`, `TRACE#*` |
| | EvidenceBundleReadWrite | GetItem, PutItem, Query | `-evidence-bundle` | LeadingKeys `qp1:*`, `EVIDENCE#*` |
| | ReadCaches | GetItem, Query | `-entity-link-cache`, `-researcher-metric-cache`, `-artifact-registry` | — |
| | ListRunBucket | s3:ListBucket | the base run bucket ARN only | — (unconditioned, H12-E4 O-1 option A; see the note below) |
| | ReadStoreObjects | s3:GetObject | `semantic-context/*`, `reports/evidence-bundles/*`, `<graph root>/*` | — |
| | WriteLargeEvidenceBundles | s3:PutObject | `reports/evidence-bundles/*` (bundles above 300 KB, STORAGE.md 4.4) | — |
| | QueryProductionIndexes | s3vectors:QueryVectors, GetVectors | the five index ARNs | — |
| | NeptuneReadOpenCypher (only with `neptune_cluster_resource_id`) | neptune-db:ReadDataViaQuery | `arn:aws:neptune-db:us-east-2:<acct>:<cluster resource id>/*` | QueryLanguage `opencypher` (IgnoreCase) |
| | InvokeApprovedModels (only with `model_invoke_enabled`) | bedrock:InvokeModel | `generation_model_arns` only (since Phase 13, M5) | — |
| | InvokeQueryEmbeddingModel (only with `query_embedding_enabled`, Phase 13 M5) | bedrock:InvokeModel | the Titan V2 foundation-model ARN only | — |
| jobs-api | ReadJobsAndAnswers / ReadBundles / ListRunBucket / ReadLargeEvidenceBundles | GetItem, Query; s3:ListBucket; s3:GetObject | `-query-session` (`JOB#*`, `run1:*`), `-evidence-bundle` (`qp1:*`), the base run bucket, `reports/evidence-bundles/*` | LeadingKeys; ListBucket unconditioned (no graph read) |
| evidence-api | ReadEvidence / ListRunBucket / ReadLargeEvidenceBundles | GetItem, Query; s3:ListBucket; s3:GetObject | `-evidence-bundle` (`qp1:*`, `EVIDENCE#*`), the base run bucket, `reports/evidence-bundles/*` | LeadingKeys; ListBucket unconditioned |
| graph-api | ReadArtifactRegistry; NeptuneReadOpenCypher (gated) | GetItem, Query; ReadDataViaQuery | `-artifact-registry`; the cluster | as above |
| explain-api | ReadAuditsTracesAnswers | GetItem, Query | `-query-session` (`AUDIT#*`, `TRACE#*`, `run1:*`) | LeadingKeys |

Sources: SERVICES.md section 7 (which repositories each role calls); STORAGE.md sections 4.3,
4.4, 17.8 and 18 (keys, tables, `AUDIT#`), 18.9 (the runtime IAM open item: GetItem, PutItem,
UpdateItem and Query on QuerySession and EvidenceBundle, plus the prefixes); and
`ports/KeyValueTable.scala` (get, put, update, query, batchPut; there is no delete). Items to
confirm with storage-engineer and service-engineer when SWO-1 wires the `aws` backend
(`[U]`): whether graph-api reads ArtifactRegistry directly; whether the workflow reads
`run-ledger` (not granted); and whether `neptune-db:GetQueryStatus` is needed (not granted; the
work order allows ReadDataViaQuery only).

**`s3:ListBucket` on the task roles (review R-P12-1 M2; O-1 resolved by H12-E4, option A, in
IR12-5).** Without `s3:ListBucket`, S3 answers a `GetObject` of a missing key with 403, which the
storage adapters classify as AUTHORIZATION instead of FILE_MISSING or absent
(`modules/storage/STORAGE.md` section 14 item 28, about lines 1902-1907: S3 is expected to answer
404 `NoSuchKey` only when the caller holds `s3:ListBucket` on the bucket). Section 9.1 (review
R-P7 m3) records that object requests carry no `s3:prefix` key, so a prefix-conditioned ListBucket
(the IR12-3 form) is not expected to count for that check. The grant is therefore one
**unconditioned** `s3:ListBucket` statement (`ListRunBucket`) on the base run bucket ARN only, for
exactly query-api, query-worker, jobs-api and evidence-api; graph-api and explain-api read no S3
and get none. This is the same form the `data` and `storage-it` loader roles hold. No other bucket,
no new object action, no write or delete action was added.

**Trade-off (accepted by the human, H12-E4).** These four roles can list every object key name in
the run bucket (for example `input/`, `output/`, `emr-logs/`, `spark-events/` key names). They
cannot read the contents of other objects: `s3:GetObject` and `s3:PutObject` stay limited to the
prefixes in the table above. **Live AWS verification of the 404 behaviour remains required**
(SWO-4, the first approved `RequiresAws` window); until then it is [U].

Execution role: `ecr:GetAuthorizationToken` (`*`); BatchCheckLayerAvailability,
GetDownloadUrlForLayer and BatchGetImage on the one repository; `logs:CreateLogStream` and
`PutLogEvents` on `arn:aws:logs:us-east-2:<account>:log-group:<name>:*` for the six service log
groups (review R-P12-1 m5: the documented ARN form for log-stream actions, [U]; replaces the earlier
`:log-stream:*` form); `secretsmanager:GetSecretValue` on the one secret. No `kms:Decrypt` is
granted, because the secret uses the AWS managed key [U].

Step Functions role (IR12-3, I12-4 items 7-10): `elasticmapreduce:DescribeStep` only, on EMR
clusters tagged `project=scholarchain` (statement `DescribeStepsOnProjectClusters`), and log
delivery (`*`). The state machine is watch-only (`workflow/states.tf` calls only
`aws-sdk:emr:describeStep`), so AddJobFlowSteps, CancelSteps and the `.sync` managed EventBridge
rule grants were removed. It has no RunJobFlow, no TerminateJobFlows, no scaling and no PassRole:
cluster capacity stays with the reviewed EMR Terraform (H12-A13). A launching state machine
(HD-11) would be a reviewed change to this policy.

Deployment role: ECR push and inspection on the one repository, including
`ecr:DescribeRepositories` (IR12-3, review R-P12-1 M1: deploy.sh and rollback.sh read the
repository URI); `ec2:DescribeVpcEndpoints` on `*` (statement `DescribeVpcEndpointsReadOnly`; no
resource-level permission [U]; read-only; deploy.sh `prerequisite-endpoints`); UpdateService and
DescribeServices on the six service ARNs; DescribeClusters; ListTasks (cluster condition);
DescribeTasks on the cluster's tasks; DescribeTaskDefinition (`*`); FilterLogEvents and
GetLogEvents on `log-group:<name>:*` of the six service log groups (m5). **Not granted (HD-16,
decided H12-E3):** `ecs:RegisterTaskDefinition`, `iam:PassRole`, `ecs:TagResource`,
`ecs:ListTagsForResource` (section 15.3). **Residual:** `ecs:UpdateService` can also change
`desiredCount`, and there is no IAM condition key for it (capacity, HD-5).

Data store names: since IR12-3 the defaults follow `modules/naming`, so the task policies name the
`data` root's stores (`scholarchain-<environment>-<suffix>`, `scholarchain-<environment>-vectors`)
without any override. An explicit `table_prefix` and `vector_bucket_name` (for example
`scholarchain-it` and `scholarchain-it-vectors`) scope them to the `storage-it` stores instead.
`production_index_names` is unchanged (equal to `keys(module.naming.production_indexes)`). The
`data_store_names` output records the resolved names the policies are scoped to.

### 13.10 Human-only steps (after a recorded approval; never by an agent)

1. Plan in the order of `PLANNING.md` section 3, review against section 13.8 and `PLANNING.md`
   section 5, and record the checksums.
2. Apply `network` and `identity` (and `foundation` if the budget is wanted).
3. **Set the secret value** (outside Terraform, never in a file in the repository). Enter it
   with the console, or with
   `aws secretsmanager put-secret-value --secret-id <api_key_hashes_secret_arn> --secret-string file://<private file outside the repository>`
   holding the JSON array of `{"id", "sha256", "scopes"}` (hashes only, SERVICES.md section 5).
   Then delete the private file. Until a value is set, a task fails to start (fail closed).
4. After the production Neptune root (I12-2) is applied, set `neptune_cluster_resource_id` from
   its output and re-plan `identity` (3 policies change in place).
5. Only for an approved runtime window: `interface_endpoints_enabled = true`, ingress if wanted,
   ECS desired counts above 0 (I12-2), then back to the defaults at the end of the window.

### 13.11 Human decisions needed (I12-1)

| ID | Decision |
|---|---|
| HD-1 | Confirm or reject the ingress design (H12-A5) after documentation verification of C3, C5, C6 and C7, and the pricing. The agent could not read the documentation in this session. |
| HD-2 | C1 (S3 Vectors endpoint), C2 (model ARNs and budget), C10 (Voyage fallback without egress): the options in section 13.7 |
| HD-3 | Whether to add the five missing required tags to the live `base` root (an in-place tag update, no replacement) or leave `base` untouched |
| HD-4 | Whether to enable the budget (`budget_enabled`), after checking the existing account budgets; and when to activate cost-allocation tags |
| HD-5 | Capacity: the deployment role can change ECS desired counts (no IAM condition exists). Accept, with scripts and approvals as the guard (I12-3), or require Terraform-only capacity changes. |
| HD-6 | A `.gitignore` rule for private variable files (`/infra/terraform/**/*.tfvars`, keeping `*.tfvars.example`) is build-engineer's (`.gitignore` owner) |
| HD-7 | P7: plan permissions and the remote-state migration (`REMOTE-STATE.md`), when wanted |
| HD-8 | Interface endpoints in 1 AZ (default, cheaper, cross-AZ traffic) or 2 AZs |
| HD-17 | VPC-wide private DNS of the interface endpoints (section 13.3, review R-P12-1 m2): keep the documented operating rule (endpoints only in runtime windows, never during an EMR run), or admit the EMR groups to the `endpoints` group in a reviewed `network` change |

All human decisions HD-1 to HD-18 are consolidated in section 16.

### 13.12 Phase 7, 8 and 10 prerequisites (H12-C)

| Prerequisite | Source | Status after I12-1 |
|---|---|---|
| Runtime IAM: GetItem, PutItem, UpdateItem, Query on QuerySession and EvidenceBundle, with the `JOB#`, `JOBQ#`, `IDEMPOTENCY#`, `TRACE#` and `EVIDENCE#` prefixes (plus `run1:`, `AUDIT#`, `qp1:`) | STORAGE.md 17.8, 18.9 | **Addressed** in `identity` (section 13.9) |
| Runtime writes to QuerySession and EvidenceBundle | section 9.1 open item; STORAGE.md 4.3 | **Addressed** (query-api, query-worker task roles) |
| ECS task trust of the runtime roles | section 9.1 open item | **Addressed** (new per-role task roles trust `ecs-tasks.amazonaws.com` with SourceAccount and SourceArn; the IT runtime role of `storage-it` is unchanged) |
| API key hashes in Secrets Manager by ARN (`auth.keys-secret-arn`, `auth.keys-env`) | SERVICES.md 5, 6 | **Addressed** (secret container and execution-role read; the value is a human step, section 13.10) |
| `/metrics` not public | SERVICES.md 9 (D10-D9), H12-A15 | **Addressed** (no public route) |
| TTL on `expiresAt` for QuerySession | STORAGE.md 4.3, 18.9 | **Addressed by I12-2** (`data/dynamodb.tf`, section 14.3) |
| Neptune query-timeout parameter | STORAGE.md 18.9 | **Addressed by I12-2**, moved to the instance parameter group only in Phase 13 (H13-16; `neptune/neptune.tf`, 15,000 ms; section 14.5) |
| Neptune in-VPC client choice | section 10.3, H12-A9 | **Human decision** (O12-2): options and a recommendation in section 14.5, not implemented |

## 14. Phase 12 data, compute, workflow, observability, cost and safety (work order I12-2)

Authority: work order I12-2; decisions H12-A1 to A16 and H12-E1
(`docs/agent-runs/phase-12/decision-register.md`). **Nothing in this section has been planned,
applied or deployed. No AWS request of any kind was made to write it.** No documentation or
registry server was available to the agent, so every AWS documentation and price fact here is
`[U]` (from general knowledge, not re-read) unless it cites a verified source. The only verified
prices are the Phase 6 Pricing API rates of section 2 (report I1, us-east-2).

**Guard block during I12-2 (H12-E1).** A Bash edit of `identity/variables.tf`, `main.tf` and
`outputs.tf`, which would have made identity's data-store defaults follow the `data` root and
narrowed the Step Functions policy, was blocked by the guard ("Bash command mutates Terraform
state"). It was not retried by any other means. **Resolved in IR12-3** (human decision H12-E3,
I12-4 sections A-C applied with the Edit tool only): identity's `table_prefix` and
`vector_bucket_name` now default to the `modules/naming` (`data`) names, so no override is needed
for the course environment, and the Step Functions policy grants `elasticmapreduce:DescribeStep`
only (AddJobFlowSteps, CancelSteps and the `.sync` managed-rule grants were removed; section 13.9,
HD-14).

### 14.1 Data lake (category 4): one bucket, prefixes per data class

No new bucket. The live `base` run bucket already has SSE-S3, all four public-access-block
settings, BucketOwnerEnforced, a TLS-only policy and `force_destroy = false`. A second bucket would
add a second policy, lifecycle and public-access configuration to keep in step and buys no
isolation that the prefix-scoped role policies do not already give.

| Data class | Prefix in the base bucket | Writer (role) | Readers | Lifecycle | Versioning need |
|---|---|---|---|---|---|
| Raw source datasets (DBLP, OpenAlex, Crossref, ORCID) for EMR | `input/raw/<source>/<snapshot>/` (convention; any key under `input/` works) | the human (upload) | EMR instance role (`input/*` read-only) | none (provenance; the human deletes) | no: written once by the human |
| Uploaded curated Hadoop tree (Phase 6) | `input/hadoop/` | the human | EMR (GraphRun) | none | no |
| Curated Hadoop output from EMR (AG-09) | `output/hadoop/curated/`, with `rejects/`, `reports/` (run evidence) and `_work/` (scratch) beside it (HADOOP.md "Hadoop-owned directories") | EMR stage `hadoop` (`output/*`) | EMR stage `graph` (`--curated-root s3a://<bucket>/output/hadoop`), the human (fetch for ER) | none (scratch expiry not implemented, below) | no: the pipeline never overwrites (manifest create-only) |
| Entity-resolution root | `input/er/` | the human (upload after the local ResolveRun) | EMR stage `graph` | none | no |
| Graph output | `output/graph/graph/run=<label>/` | EMR stage `graph` | loaders, ingest, runtime task roles (`<graph root>/*` read) | none | no: GraphRun publishes once with `_RUN_COMPLETE.json` |
| RAG semantic context | `scholarchain/semantic-context/` | data loader and ingest roles (put-if-absent) | query-api, query-worker | none | no: keys never overwritten |
| Evidence bundles and reports | `scholarchain/reports/` (incl. `evidence-bundles/`, `embedding-ingest/`) | loaders, ingest, query roles (large bundles) | runtime roles | **never expired** (evidence) | no: put-if-absent |
| Artifacts | `jars/`, `config/` | the human (upload script refuses to overwrite) | EMR | none | no |
| Logs | `emr-logs/` (EMR log URI), `spark-events/` (event logs), `scholarchain/logs/` | EMR, loaders | the human | `emr-logs/` 30 days (existing rule); **`spark-events/` never expired** (section 1.4) | no |
| Scratch | `work/`, `output/hadoop/_work/` | EMR | EMR | none (not implemented, below) | no |

**Lifecycle (`base` unchanged, H12-E4).** `base` is byte-identical to `ec051a6`: its lifecycle
configuration keeps exactly the existing rules (`emr-logs/` expiry and the incomplete-multipart
abort), so the `base` drift-check plan is **No changes**. Scratch expiry for `work/` and
`output/hadoop/_work/` is not implemented in `base` (H12-E4, HD-9). If it is ever needed, it is a
later reviewed change outside the live lifecycle resource, approved by the human. The lifecycle
stays one document managed by `base` only; no other root manages the bucket's lifecycle or policy.

No file in `base` changed in Phase 12.

**Versioning: off for every class (unchanged).** Every writer is create-only or put-if-absent, so
versioning would protect against no overwrite that the code can make; it would keep every deleted
or superseded object as a billable noncurrent version, and once enabled a bucket can only be
suspended, never returned to "never versioned". Deletion safeguards instead: no role except the
EMR instance role has `s3:DeleteObject`, and that role only on `output/*`, `work/*`, `emr-logs/*`
and `spark-events/*`; `force_destroy = false`; the guard blocks agent S3 deletes. A persistent
environment that needs recovery from human error should enable versioning in a reviewed `base`
change (HD-9).

**Glue: not used.** No Athena query, Glue job or crawler reads the lake; Spark and the loaders read
fixed layouts by path (CuratedLayout, the graph load manifests), so a catalog would be unused.

### 14.2 Resources per root (counted from the code; no plan was run)

| Root | Defaults | With flags |
|---|---|---|
| `base` | 0 changes | — (no flags; unchanged from `ec051a6`, H12-E4) |
| `emr-run` | 1 (`aws_emr_cluster.graph_run`), as in Phase 6 | 2 with `managed_scaling_enabled` (`aws_emr_managed_scaling_policy.run`) |
| `data` | 12: 6 tables, 1 vector bucket, 5 indexes | +2 with `loader_role_enabled`, +2 with `embedding_ingest_enabled` |
| `neptune` | 3 since Phase 13 (H13-16): subnet group, bulk-loader role and policy (was 5) | +4 with `neptune_enabled` (cluster, instance, cluster and instance parameter groups), +1 when the `data` loader role also exists |
| `runtime` | 21: ECR repository and lifecycle policy, ECS cluster, 6 log groups, 6 task definitions (`skip_destroy = true` since Phase 13), 6 services (desired 0) | — (Cloud Map registration is an attribute of the 5 routed services) |
| `workflow` | 7: log group, state machine, 2 queues, redrive-allow policy, 2 queue policies | — |
| `observability` | 0 | 1 dashboard; 7 alarms (+1 API with ingress, +1 Neptune with monitoring) |

### 14.3 DynamoDB (`data`, category 6)

Six tables (`scholarchain-<environment>-<suffix>`, suffixes of STORAGE.md section 4; checked
against `storage-it/dynamodb.tf` and STORAGE.md section 18: Phase 10 added item kinds, not
tables). `pk`/`sk` strings, no index, on demand (no idle charge; provisioned capacity would bill per
hour). **TTL on `expiresAt` for QuerySession only** (job hints and idempotency records, STORAGE.md
sections 4.3, 18.9); no other table has a transient item. **PITR and deletion protection:**
`stateful_protection_enabled`, default false for the disposable course environment (PITR bills per
GB-month [U]; every table is rebuilt from S3 or holds per-request records; protection would block
the end-of-course destroy). A precondition refuses `cost_guard = persistent` without it (H12-A8).

The `data` loader and ingest roles mirror the `storage-it` ones (sections 9.1, 11.2), scoped to
these names and off by default. Since Phase 13 (H13-15) the `data` embedding-ingest role also holds
the SQS actions on the `workflow` embedding queue and DLQ (section 14.6); the `storage-it` role does
not. Each policy document now carries its role's count (SWO-11 n2), so a disabled role reads no
document at plan time. The runtime task roles are in `identity` (section 13.9); since
IR12-3 identity's defaults already name these tables and this vector bucket (`modules/naming`).

### 14.4 EMR (`emr-run`, category 5)

`emr-run` now takes `stage = "graph"` (default) or `"hadoop"`.

- **Phase 6 reproducibility.** With the e301 `run.auto.tfvars` and every new variable at its
  default, the cluster name, release, instance groups, step (name, arguments, timeout wrapper),
  configurations, tags and bounds are those of Phase 6. The one difference is `applications =
  ["Hadoop", "Spark"]` (was `["Spark"]`): EMR installs Hadoop on every cluster and Spark on YARN
  depends on it [U], so this is expected to change nothing on the nodes; the plan shows it, and
  each run is a new cluster anyway. `graph_run_id`, `hadoop_run_id` and `er_run_id` are now
  nullable; a precondition requires all three for stage graph, so a missing ID still stops the plan.
- **Stage hadoop (AG-09).** Arguments read from `HadoopDriver.scala` and HADOOP.md (not changed):
  `--config <local file>` (read with java.nio `Paths.get`, so it must be local), `--input
  <source>:<snapshot>:<uri>` (repeatable; URIs, read through S3A), `--run-id`, `--started-at`,
  `--code-version`. Steps, all `TERMINATE_CLUSTER`, all wrapped in `timeout`:
  1. `hadoop fs -copyToLocal s3://<bucket>/<jar_key> /tmp/scholarchain-hadoop-<label>.jar` (bound `fetch_timeout_seconds`, default 300 s);
  2. the same for `<config_key>` to `/tmp/scholarchain-hadoop-<label>.conf`;
  3. `bash -c 'printf ... | sha256sum --check --strict -' <jar_sha256> <jar path>` (values passed as positional parameters, never in the script text; 120 s);
  4. `timeout --kill-after=120 2700 hadoop jar <jar> scholarchain.hadoop.pipeline.HadoopDriver --config <conf> --input ... --run-id <hadoop_run_id> --started-at <started_at> --code-version <git sha>`.

  Worst case: 2 x (300 + 30) + 130 + 2,820 = 3,610 s (about 60 minutes), plus provisioning. The
  configuration's `scholarchain.hadoop.output-root` must be `s3a://<bucket>/output/hadoop` (or
  another `output/` prefix): the instance role writes only `output/*`, `work/*`, `emr-logs/*`,
  `spark-events/*`. Terraform cannot read the file; the run fails with an access error otherwise.
  The graph stage then reads it with `hadoop_input_prefix = "output/hadoop"` (now accepted).
- **Managed scaling** (`managed_scaling_enabled`, default false): `aws_emr_managed_scaling_policy`
  on the core group, minimum `core_instance_count` (default 1), maximum `managed_scaling_max_units`
  (default 3, allowed 2 or 3, must exceed the minimum), all on-demand. The limits count core and
  task nodes, not the primary [U]. No Spot (no failure handling is implemented). Scale-in of core
  nodes decommissions HDFS data nodes, which EMR does gracefully [U]; the jobs keep their data in
  S3. The graph stage has a fixed executor count (dynamic allocation off), so scaling is meant for
  the hadoop stage and the Phase 15 experiments.
- **Kept:** idle auto-termination 900 s, `keep_job_flow_alive_when_no_steps = false`, termination
  protection off, log URI `s3://<bucket>/emr-logs/`. **No bootstrap action** (nothing to install:
  the jars are fat jars and the steps use only `hadoop`, `bash`, `sha256sum` and `timeout`).
- **Cost bound** (Phase 6 Pricing API rates, section 2: $0.2554 per m5.xlarge node-hour all-in):
  1 primary + 1 core: $0.51 per hour; at the scaling maximum (1 + 3): **$1.02 per hour**. One hadoop
  attempt bounded at about 75 minutes including provisioning [U]: about $0.64 without scaling,
  about $1.28 if it stayed at the maximum the whole time, plus S3 requests.
- **Destroy after every run** as in section 6.1: the destroy plan shows 1 to destroy (2 with the
  scaling policy). Whether deleting the scaling policy of an already terminated cluster succeeds
  is [U] (risk R-4).
- **Main-Class [U]:** `hadoop jar <jar> <class> <args>` passes the class name as the first program
  argument if the jar's manifest names a `Main-Class`. The assembly on disk from 2026-11-03 has no
  `Main-Class` (checked with `unzip -p ... META-INF/MANIFEST.MF`), but a current build may (sbt
  sets it when one main exists). The human checks the manifest of the uploaded jar before the
  launch; with a `Main-Class`, HadoopDriver exits 2 (usage error, "odd argument count") before it
  reads anything. Confirmation by hadoop-engineer and build-engineer: HD-12.

### 14.5 Neptune (`neptune`, category 7)

Smallest suitable configuration: one provisioned `db.t4g.medium` (or `db.t3.medium`) instance,
STORAGE.md section 11 item 4. Serverless was not chosen (its minimum bills per NCU-hour while the
cluster exists; a comparison needs prices not read here [U]). The engine version has no default:
the human picks an exact version that offers the class (`describe-orderable-db-instance-options`,
[U]). Since Phase 13 (H13-16) the parameter-group family is derived from it (`1.N.x.y` ->
`neptune1.N`); `parameter_group_family` defaults to null and, if set, must equal the derived
value (precondition).

- Private: the subnet group uses the two `network` data subnets; the cluster joins only the
  `network` `neptune` security group (8182 from `neptune-client` only; egress 443 to the S3 prefix
  list). `publicly_accessible = false`. IAM database authentication on. Storage encrypted (AWS
  managed key).
- **Query timeout (H13-16, SWO-11 m4):** `neptune_query_timeout = 15000` ms in the **instance**
  parameter group only (STORAGE.md sections 3.6, 18.9). Above the adapter's 10 s client timeout,
  so the client reports its typed error first, and far below the default (120 s [U]). A12-1
  [EVID] found the parameter absent from the cluster-level defaults of `neptune1.4` and
  `neptune1.5`, so the cluster group now sets no parameter. Its presence at instance level is [U]
  until the read-only lookup below. Both groups exist only with `neptune_enabled` and use
  `name_prefix` with `create_before_destroy`, so a family change (ForceNew) creates the new group
  and repoints the cluster and instance before the old group is deleted. Change `engine_version`
  across a major line only while `neptune_enabled = false` (nothing exists then); on a live cluster
  a major upgrade plus a group swap is a separate reviewed plan.
- **Read-only lookup before the first `neptune` plan (H13-16; the human runs it under a separate
  approval; no agent AWS call):**

  ```bash
  # 1. the family of the chosen engine version (must equal neptune1.N for 1.N.x.y):
  aws neptune describe-db-engine-versions --engine neptune --engine-version <engine_version> \
    --region us-east-2 --query 'DBEngineVersions[].[EngineVersion,DBParameterGroupFamily]' --output text
  # 2. neptune_query_timeout at instance level (expect one row; the CLI pages automatically):
  aws neptune describe-engine-default-parameters --db-parameter-group-family neptune1.N \
    --region us-east-2 --query "EngineDefaults.Parameters[?ParameterName=='neptune_query_timeout'].[ParameterName,AllowedValues,IsModifiable]" --output text
  # 3. and at cluster level (expected empty, A12-1; if present it may be moved back by a reviewed change):
  aws neptune describe-engine-default-cluster-parameters --db-parameter-group-family neptune1.N \
    --region us-east-2 --query "EngineDefaults.Parameters[?ParameterName=='neptune_query_timeout'].[ParameterName,AllowedValues]" --output text
  ```

  Record the three outputs with the plan approval. If lookup 2 is empty, remove the `parameter`
  block from the instance group in a reviewed change before the plan (the client timeout then is
  the only bound) and report it to storage-engineer.
- Backups `backup_retention_days` (default 1). `stateful_protection_enabled` (default false) turns
  on deletion protection and a final snapshot; required for `cost_guard = persistent`.
  `stop_by_utc` is required for an enabled cluster unless persistent.
- Loader and runtime access: the bulk-loader role (Neptune assumes it, S3 read and list of the
  graph root only), the loader data-plane policy on the `data` loader role (as `neptune-it` does
  for `storage-it`), and the runtime grant in `identity` (`neptune_cluster_resource_id` from this
  root's output, then a new identity plan; section 13.10 step 4).

**Neptune client: options for the human (O12-2, not implemented).** The runtime clients exist
already (ECS tasks in the `neptune-client` group). What is missing is the client from which the
human runs `StorageLoadMain` (bulk load start and status) and `NeptuneIT`.

| Option | What | Cost and effort | Fit |
|---|---|---|---|
| A | EC2 in the base public subnet, public IPv4, no inbound rule, SSM Session Manager over the internet gateway, in `neptune-client` | instance [U] plus public IPv4 $0.005/h (Phase 6 Pricing API); needs a JDK, sbt and a checkout on the instance and an AMI choice | cheapest; a public address in the VPC, though with no inbound rule |
| B | EC2 in a private application subnet with SSM interface endpoints (`ssm`, `ssmmessages`, `ec2messages`) | 3 more interface endpoints per AZ-hour [U], and a way to fetch the JDK and the repository without internet access | private, but the most moving parts |
| C | Lambda in the private subnets | no hourly charge; needs a new packaged harness, because `NeptuneIT` is an sbt suite | poor fit (new code) |
| D | One-off ECS Fargate task in the private application subnets running `StorageLoadMain` from a loader image | Fargate per run (minutes); the existing interface endpoints and ECS cluster; needs a loader image (build-engineer packaging) and a task role (the `data` loader grants) | private, no new network path, the same image pipeline (ECR, scan on push) as the services |

**Recommendation: D** as the deployed design (it keeps every task out of public subnets, H12-A4,
and reuses the reviewed network path), with **A** as a time-boxed fallback for the first approved
load window if the loader image is not ready. `NeptuneIT` stays a human-run suite on option A or
on a developer machine with a VPN, which this project does not have. The choice is HD-10.

**Phase 14 decision (H14-25, H14-27): option D of assessment S14-5a, "SSM port forwarding",
replaces the table above for the course window.** The letter is S14-5a's, not the O12-2 table's;
it is closest to O12-2 option B, without Java or a checkout on the instance. It needs no
application code change.

#### Option D: SSM port forwarding (IN14-4)

What exists (all applied and destroyed by the human, D2):

- `network`, with `loader_host_enabled = true`, `interface_endpoints_enabled = true`, and
  `interface_endpoint_services` = the six defaults plus `ssm`, `ssmmessages`, `ec2messages`
  (nine services; a precondition refuses the loader-host group without the three SSM services).
  This adds the `loader_host` security group (**no inbound rule**; its only egress is TCP 443 to
  the `endpoints` group) and an inbound 443 rule on `endpoints` from `loader_host`. With the
  defaults nothing changes.
- Root `loader-host`: one AL2023 instance (`t4g.micro`) in the first `network` application subnet
  (the AZ of the interface endpoints), with no public IP, IMDSv2 only, an encrypted root volume, no
  key pair, and security groups `loader_host` and `neptune_client`. Its role and instance profile
  carry **only** `AmazonSSMManagedInstanceCore`. Nothing runs on it except the stock SSM agent.
  The laptop makes every S3, DynamoDB and Neptune data-plane call, with the human's temporary
  loader credentials (option F plan, "Credentials without the STS module").
- **Real self-stop:** `instance_initiated_shutdown_behavior = "terminate"`, plus user data that
  runs `shutdown -h +120` at first boot (`self_stop_minutes`, 15-120), re-armed against the same
  deadline after a reboot. The instance terminates itself 2 h after boot, whatever happens. The
  state still lists it until the next refresh, which shows it as gone. The role, the instance
  profile and the attachment remain, so **a reviewed destroy plan of `loader-host` is still
  required**. Never run a normal plan and apply of the root after a self-stop: that launches a new
  instance with a new 2 h timer.
- **`stop_by_utc` (required, no default):** carried as the `cost-guard-stop-by` tag. A
  precondition refuses a plan when the stop time is past or more than 6 h after the plan time.
  **The precondition does not stop anything.** It only refuses a plan. Whether a destroy plan
  evaluates it is [U]; if it refuses the teardown plan, set any valid future time for that plan.
- **Neptune, the interface endpoints and the ECS tasks have no automatic stop.** Neptune's
  `stop_by_utc` is also only a tag and a precondition (`neptune/neptune.tf`; COSTS.md section 2).
  The only real stop for them is the human teardown below.

Human prerequisites (before any billable resource; G-F4):

1. `session-manager-plugin --version` works on the laptop (install it if missing).
2. The operator principal that starts the session holds `ssm:StartSession` on the instance
   (`arn:aws:ec2:us-east-2:<account>:instance/<id>`) **and** on the document
   `arn:aws:ssm:us-east-2::document/AWS-StartPortForwardingSessionToRemoteHost`, plus
   `ssm:TerminateSession` and `ssm:ResumeSession` on its own sessions. Whether the human's
   principal holds them is [U]. This repository does not grant them: an operator policy would be
   a separate reviewed `identity` change and a human security decision. The operator must also be
   trusted by the `data` loader role.
3. If the account has Session Manager preferences that require KMS encryption or S3 or CloudWatch
   session logging, the instance also needs `kms` or `logs` reachability and permissions it does
   not have [U]. Check the preferences (read-only) first; if any is set, stop and ask.

Sequence (all human; every apply from a reviewed, checksummed plan, PLANNING.md section 4):

```bash
# 0. No EMR run may be active: the interface endpoints use VPC-wide private DNS (section 13.3).
# 1. network: loader_host_enabled = true, interface_endpoints_enabled = true, nine services.
# 2. loader-host (stop_by_utc required; optional neptune_cluster_endpoint fills the output):
terraform -chdir=infra/terraform/loader-host init
terraform -chdir=infra/terraform/loader-host plan -var 'stop_by_utc=<ISO-8601 UTC>' -out="$PLANS/loader-host.tfplan"
# 3. neptune with neptune_enabled = true (section above), if not already applied.
# 4. Wait until the instance is Online in Fleet Manager (read-only):
aws ssm describe-instance-information --region us-east-2 \
  --filters "Key=InstanceIds,Values=<instance_id>" --query 'InstanceInformationList[].PingStatus'
# 5. Port forward (keep this terminal open); the exact command is the port_forward_command output:
terraform -chdir=infra/terraform/loader-host output -raw port_forward_command
#   aws ssm start-session --region us-east-2 --target <id> \
#     --document-name AWS-StartPortForwardingSessionToRemoteHost \
#     --parameters host=<neptune endpoint>,portNumber=8182,localPortNumber=8182
```

**`/etc/hosts`: map the real cluster hostname, never use `localhost`.** Add one line to the
laptop's `/etc/hosts` for the window:

```text
127.0.0.1   <cluster>.cluster-<id>.us-east-2.neptune.amazonaws.com
```

The storage configuration keeps the **real** writer endpoint as the Neptune endpoint. Reasons:

- TLS: the Neptune certificate names the cluster hostname. A client that connects to `localhost`
  fails the hostname check. Turning the check off is not allowed (H14-27 keeps TLS verification).
- SigV4: IAM database authentication is on. The signed request includes the `Host` header, which
  must be the cluster hostname that Neptune expects. A request signed for `localhost` is refused.
- With the mapping, the hostname resolves to 127.0.0.1, the forward carries the bytes to the
  cluster, and both checks see the real name. This is inferred (S14-5a), so it is probed first.

**First probe, no side effects:** with the forward open, a ListLoaderJobs call (HTTP GET
`/loader` on port 8182, SigV4-signed with the temporary loader credentials) only lists jobs.
`awscurl` or the AWS CLI `neptunedata list-loader-jobs` with
`--endpoint-url https://<cluster hostname>:8182` both work [U: tool choice is the human's]. A JSON
answer proves DNS, TLS, SigV4 and the forward together. A TLS or 403 error stops the load
(option F stop F-S4). Only after that is `load-neptune` run.

**Teardown order (inside the window, by 21:15 CST at the latest; each a reviewed plan):**

1. Close the port-forward session (Ctrl-C), and remove the `/etc/hosts` line.
2. `loader-host`: destroy plan, then apply (even if the instance already terminated itself).
3. `network`: `loader_host_enabled = false` and the three SSM services removed (endpoints stay
   only if the runtime window still needs them; otherwise `interface_endpoints_enabled = false`).
   The `endpoints_from_loader_host` rule references the loader-host group, so both go in one plan.
4. `neptune`: `neptune_enabled = false` (or follow the option F teardown, G-F8).
5. Delete the temporary loader profile from `~/.aws/credentials`.
6. Read-only check that no instance with tag `stack = loader-host` remains:
   `aws ec2 describe-instances --region us-east-2 --filters Name=tag:stack,Values=loader-host --query 'Reservations[].Instances[].[InstanceId,State.Name]'`.

Residual risks: `AmazonSSMManagedInstanceCore` allows `ssm:GetParameter(s)` on every parameter
of the account (the project keeps no secret in Parameter Store) [U: managed policy text not re-read].
The `endpoints` group admits the loader host to **every** interface endpoint, but its role
allows only the SSM agent. Endpoint policies stay at the default (section 13.8). The SSM endpoints'
private DNS is VPC-wide, so an EMR node's SSM agent would also be redirected and dropped. That is
one more reason not to overlap with an EMR run.

### 14.6 Workflow and messaging (`workflow`, category 11)

The pipeline's entry points as built: Hadoop (`HadoopDriver`, EMR stage hadoop), entity
resolution (`ResolveRun`, **local file system only**: java.nio paths and POSIX permissions, so not
an EMR or Fargate stage without new code), Spark (`GraphRun`, EMR stage graph) and the storage load
(`StorageLoadMain`, human-run with the loader role; its Neptune part needs the client of section
14.5).

The state machine `scholarchain-<environment>-bounded-pipeline` therefore **watches one EMR stage
run** that the human launched through the reviewed `emr-run` apply: input `{stage, clusterId,
stepId}` (the stage's last step), `DescribeStep` every `poll_seconds` (60) until `COMPLETED` (the
next stage is named in the output with `automated = false`) or `CANCELLED`, `FAILED`,
`INTERRUPTED` or `CANCEL_PENDING` (fail). Timeout `max_execution_seconds` (7,200). It creates,
resizes and terminates nothing; a timeout ends only the watch. Logging level ALL to its log group
(IDs and states only). `run-bounded-pipeline.sh` (I12-3) starts it.

Alternative not chosen (HD-11): a state machine that launches the cluster itself
(`elasticmapreduce:createCluster.sync`, then `addStep.sync`, then `terminateCluster`). It needs
`RunJobFlow`, `TerminateJobFlows` and `iam:PassRole` of the EMR roles for the Step Functions role and
a cluster kept alive between steps, which conflicts with "no keep-alive" and with capacity staying
in reviewed Terraform.

**SQS:** the embedding queue and its DLQ (STORAGE.md section 16.4, `SqsWorkQueue`, built in
Phase 13, St13-1 and SWO-3): queue default visibility 900 s since Phase 13 (was 300 s; the consumer
sets `VisibilityTimeout` 900 s on every receive and heartbeats every 300 s, so the queue default
applies only to a receive that sets none), redrive to the DLQ after `maxReceiveCount = 3` (PlanBounds
`maxReceives`; the consumer itself dead-letters at `receiveCount >= maxReceives`), retention 4 days
(DLQ 14 days), long polling 20 s, SQS-managed SSE, TLS-only queue policies, the DLQ is the redrive
target of this source queue only. **Consumer (H13-15):** `RagCorpusMain ingest --queue sqs`, run by
the human in an approved ingestion window under the `data` embedding-ingest role
(`embedding_ingest_enabled`), the only role with SQS actions: `SendMessage` (producer batches and
the consumer's dead-letter send), `ReceiveMessage`, `DeleteMessage`, `ChangeMessageVisibility`,
`GetQueueAttributes`, `GetQueueUrl`, on the queue and DLQ ARNs built from `modules/naming`. No
`PurgeQueue`, no queue administration and no redrive action (`StartMessageMoveTask` and its
relatives): a DLQ redrive is a human step under the human's own credentials. The `workflow`
outputs `embedding_queue_url` and `embedding_dlq_url` are the values of
`SCHOLARCHAIN_STORE_QUEUE_EMBEDDING_URL` and `..._DLQ_URL`; `embedding_queue_arn` and
`embedding_dlq_arn` equal the granted ARNs. No SQS interface endpoint (the consumer runs outside
the VPC). Foreign or malformed messages are left in place and count toward `maxReceiveCount`
(STORAGE.md section 16.4). No other queue is designed (the query worker keeps its DynamoDB job
claim, STORAGE.md section 18.2). EventBridge: not used.

### 14.7 Runtime compute (`runtime`, category 10)

- ECR: one repository (`scholarchain-<environment>-services`), `IMMUTABLE` tags, scan on push,
  AES256, `force_delete = false`; lifecycle: untagged after 1 day, keep the newest 20 images.
- ECS cluster (Container Insights off by default: billable custom metrics [U]); 6 log groups
  (retention 14 days); 6 Fargate task definitions (one image `<repo>:<image_tag>`, `image_tag` a
  required 40-hex Git SHA; `SCHOLARCHAIN_SERVICE_ROLE` per role; `SCHOLARCHAIN_SERVICES_CONFIG` =
  `services_config_path`; secret `SCHOLARCHAIN_API_KEY_HASHES` from the identity secret **by ARN**;
  read-only root file system with a task-local `/tmp`; user 10001; port 8080; awslogs).
- **Task store environment (Phase 13 M1; SERVICES.md section 6.1).** Every role receives the same
  non-secret variables, read through `terraform_remote_state` (no `defaults`): `base` gives the run
  bucket; identity's `data_store_names` output gives the prefixes, the table prefix and the vector
  bucket, so the task reads exactly what its task-role policy names; `neptune` gives
  `neptune_enabled`, `port` and the endpoint.

  | Variable | Value |
  |---|---|
  | `SCHOLARCHAIN_STORE_CREDENTIALS` | `container` (ECS task role through `ContainerCredentialsProvider`, H13-13) |
  | `SCHOLARCHAIN_STORE_DYNAMODB_TABLE_PREFIX` | identity `table_prefix` (course: `scholarchain-course`) |
  | `SCHOLARCHAIN_STORE_GRAPH_ROOT` | `s3://<base bucket>/<graph_root_prefix>` (course: `output/graph`) |
  | `SCHOLARCHAIN_STORE_NEPTUNE_ENDPOINT` | `neptune` `cluster_endpoint`; **left out while `neptune_enabled = false`** |
  | `SCHOLARCHAIN_STORE_NEPTUNE_PORT` | `neptune` `port` (8182) |
  | `SCHOLARCHAIN_STORE_ROOT` | `s3://<base bucket>/<store_root_prefix>` (course: `scholarchain`) |
  | `SCHOLARCHAIN_STORE_VECTORS_BUCKET` | identity `vector_bucket_name` (course: `scholarchain-course-vectors`) |

  `SCHOLARCHAIN_RAG_BEDROCK_MODEL_ID` and `..._REGION` are never set: the deployed configuration
  has no `bedrock` block, and either variable fails startup (Sv13-1). Null-safe endpoint: Terraform
  stores no null output, so `cluster_endpoint` is absent from a disabled `neptune` state; runtime
  reads it with `try()` only when the strictly read `neptune_enabled` is true. The output
  `task_store_environment` shows the resolved values in the plan. Order of applies for a live
  window (M10): `neptune` with `neptune_enabled = true`, then `identity` with
  `neptune_cluster_resource_id`, then `runtime`.
- 6 services, **desired count 0**, private application subnets, no public IP, groups `services` and
  `neptune-client`, deployment circuit breaker with rollback, minimum healthy 0 % and maximum 100 %
  (never more tasks than desired). The five routed roles register in their Cloud Map services
  (SRV, container `service`, port 8080) when `network` ingress is enabled; `query-worker` never does.
- **Preconditions:** a desired count above 0 is refused unless `services_backend_ready = true` (the
  operator's confirmation for the image of `image_tag`: built with the `aws` backend of SWO-1
  (Sv13-1) and the deployed configuration at `services_config_path` (B13-2), and the graph run of
  the environment loaded and ACTIVE), the `network` interface endpoints are enabled, and the
  Neptune endpoint is known (`neptune_enabled = true` in the `neptune` state). Without the endpoint
  every role fails its store-section validation at startup.
- Terraform is authoritative for the task definition and desired count: a later plan shows any
  change made by `deploy.sh` (task definition and desired count) or `rollback.sh` (task definition
  only; it never changes a desired count) (HD-5).
- **Revision retention (H13-8, SWO-9): `skip_destroy = true`** on `aws_ecs_task_definition.service`
  (`track_latest` stays unset, HD-16). A changed container definition (new `image_tag`, new
  environment) replaces the resource: Terraform registers revision N+1 and, with `skip_destroy`,
  leaves revision N ACTIVE instead of deregistering it. `rollback.sh` accepts only ACTIVE revisions,
  so a rollback to an earlier Git SHA works without a new apply, within `--max-lookback` (default
  30, at most 100) and while the image is still in ECR (`ecr_keep_images`, default 20). Revisions
  registered before an apply with `skip_destroy = true` follow the old behaviour (deregistered on
  replacement). Rollback remains drift that the next `runtime` plan reverts to `image_tag` (HD-5).
  That the argument exists in provider 6.73.0 is shown by `terraform validate`; its exact
  semantics are [U] (S13-3): the first `runtime` plan must show `skip_destroy = true` on all six,
  and the first replacement must leave the old revision ACTIVE (read-only check:
  `aws ecs describe-task-definition --task-definition scholarchain-course-<role>:<N>
  --query taskDefinition.status`).
- **Cleanup implications (O13-4).** A `runtime` destroy only forgets the task definitions; every
  revision stays ACTIVE. Retained revisions have no charge [U] and run nothing, but they keep the
  image reference and the task and execution role ARNs. `cleanup.sh` counts them per family
  (read-only, `INVENTORY ecs task-definition family ... active-revisions=N`) and never
  deregisters them. Deregistration and deletion are the human-only step of section 14.10.

**Sizing (512 MiB not assumed; nothing was measured):** the image runs `java
-XX:InitialRAMPercentage=50.0 -XX:MaxRAMPercentage=75.0`, so the heap is 75 % of the task memory
and 25 % is left for metaspace, code cache, thread stacks and direct buffers.

| Role | CPU / memory | Heap (75 %) | Basis |
|---|---|---|---|
| query-api | 1 vCPU / 2048 MiB | 1536 MiB | 16 HTTP handler threads (queue 64), 4 workflow threads (each a full RuntimeWorkflow run: graph, vector and evidence reads, ranking, synthesis, verification; evidence bundles up to 300 KB inline, documents up to 1 MiB each), 16 store threads, AWS SDK clients for DynamoDB, S3, S3 Vectors and Bedrock; about 40 threads at 1 MiB stack each |
| query-worker | 1 vCPU / 2048 MiB | 1536 MiB | the same workflow per claimed job (job timeout 120 s) |
| jobs-api, evidence-api, graph-api, explain-api | 0.5 vCPU / 1024 MiB | 768 MiB | 16 handler and 16 store threads, read-only paths (graph pages: at most 3 one-hop queries, frontier cap 1,000 nodes); no workflow |

The services hold no in-process cache that grows with data (SERVICES.md sections 4, 7). These
sizes are a starting point for Phase 15; the `ecs_memory` alarms (section 14.8) show when the two
workflow roles need more. The Fargate CPU and memory combinations accepted by the validation are
[U] (ECS Developer Guide, Fargate task sizes).

**README service list mapped to the six roles (consolidation).**

| README service | Role | Why |
|---|---|---|
| query | query-api | the synchronous API and job creation |
| graph retrieval, vector retrieval, ranking, answer synthesis, verification | inside query-api and query-worker | they are stages of rag's `RuntimeWorkflow`, one in-process pipeline with per-stage budgets (10 s per stage, 60 s total); splitting them would add a network hop and a contract per stage that no code has |
| workers | query-worker | asynchronous jobs, scaled separately from the API |
| (graph exploration, evidence, jobs, explain APIs) | graph-api, evidence-api, jobs-api, explain-api | read paths with their own scaling and their own read-only task roles |

Independent scaling is kept where load differs: synchronous queries, asynchronous work and the four
read APIs each have their own service and desired count. Autoscaling policies are not added until
the human sets capacity thresholds (P8).

### 14.8 Observability (`observability`, category 12)

Log groups with retention: six service groups (`runtime`), the state machine group (`workflow`),
the HTTP API access log (`network`). EMR writes to S3 (`emr-logs/`, 30-day expiry), not CloudWatch
Logs. Dashboard (`dashboard_enabled`) and alarms (`alarms_enabled`) default to false.

| Metric source | Emitted by | On the dashboard / alarms |
|---|---|---|
| ECS CPU and memory per service | AWS (AWS/ECS, while tasks run) | dashboard; memory alarm for query-api and query-worker |
| SQS queue depth, age, DLQ depth | AWS (AWS/SQS) | dashboard; DLQ alarm |
| DynamoDB consumed capacity and throttle events per table | AWS (AWS/DynamoDB) | dashboard; read and write throttle alarms (metric math over the six tables) |
| Neptune CPU, request queue, openCypher and Gremlin request rates | AWS (AWS/Neptune) | with `neptune_monitoring_enabled`; CPU alarm |
| EMR nodes, YARN memory, pending containers, idleness | AWS (AWS/ElasticMapReduce, per cluster) | with `emr_cluster_id` (per run, Phase 15) |
| Step Functions executions | AWS (AWS/States) | dashboard; failed and timed-out alarms |
| API Gateway count, 4xx, 5xx, latency, integration latency | AWS (AWS/ApiGateway) | when ingress exists; 5xx alarm |
| Service requests, latency per route, pools, breakers, jobs, worker outcomes | **implemented code**, on `/metrics` only (Prometheus text, authenticated `read` scope) | **not collected**: CloudWatch does not scrape it, no collector is deployed, and `/metrics` is never routed publicly |
| LLM usage (tokens, calls) | stored per query in the audit, not a metric | **needs later integration** |
| S3 Vectors client metrics, storage retry counts | not instrumented | **needs later integration** |

### 14.9 OpenSearch (category 9)

**Excluded (H12-A11).** No implemented and evaluated hot or hybrid tier uses it; S3 Vectors is the
semantic store.

### 14.10 Cost and safety (category 13)

- Activation flags, all off or zero by default: `neptune_enabled`, `interface_endpoints_enabled`
  and `ingress_enabled` (`network`), ECS `desired_counts`, EMR (exists only per approved run;
  `managed_scaling_enabled`), `dashboard_enabled`, `alarms_enabled`, `container_insights`,
  `budget_enabled`, the human-assumed roles, `model_invoke_enabled`.
- Deletion protection for persistent environments: `stateful_protection_enabled` in `data` and
  `neptune` (required by precondition when `cost_guard = persistent`); ECR `force_delete = false`;
  the base bucket's `force_destroy = false`.
- Variable files: `environments/course.tfvars.example` (no secrets, no personal data; copy outside
  the repository).
- **The `phase` default tag and immutable S3 Vectors indexes (review R-P12-1 n5; HD-18).** Every
  Phase 12 root sets `phase = "phase-12"` in the provider `default_tags` (for example
  `data/versions.tf`). A later change of that value (for example to `phase-13`) touches every tagged
  resource of the root, including the five S3 Vectors indexes, whose settings are immutable.
  Whether a tag change on an `aws_s3vectors_index` is an in-place update or forces a replacement is
  [U]. A replacement of an index destroys its vectors; `plan.sh` lists it as
  `STATEFUL-DESTROY-OR-REPLACE` and exits 5 (section 15.3), so it cannot pass review silently. Until
  HD-18 is decided, do not change `phase` in `data`: keep it, or move it from `default_tags` to the
  non-index resources in a reviewed change.

**Cleanup mode for the course environment (human only; never an agent).** `cleanup.sh` (I12-3)
lists before it deletes. The order:

1. Stop the billable parts first (each a reviewed plan and apply): `runtime` desired counts 0;
   `network` `interface_endpoints_enabled = false` and `ingress_enabled = false`; `neptune`
   `neptune_enabled = false`; no `emr-run` cluster in state (section 6.1); `observability` flags off.
2. Fetch what must be kept (graph runs, Hadoop reports, evidence, the plan records).
3. Destroy, each with its own reviewed destroy plan: `observability`, `workflow`, `runtime` (ECR
   images must be deleted first by the human, `force_delete = false`), `neptune`, `identity` (the
   secret enters its recovery window), `data` (deletes tables and vectors: data deletion),
   `network`, `foundation`, then `neptune-it`, `storage-it`, and last `base` after emptying the
   bucket (section 6.2).
4. Read-only checks: section 6.3 plus `aws ecs list-clusters`, `aws neptune describe-db-clusters`,
   `aws ec2 describe-vpc-endpoints --filters Name=tag:project,Values=scholarchain`, `aws dynamodb
   list-tables`, `aws s3vectors list-vector-buckets`, `aws ecr describe-repositories`, `aws ecs
   list-task-definitions --family-prefix scholarchain-<environment>- --status ACTIVE`, then Billing
   a day later.
5. **Retained task-definition revisions (O13-4; human only, after a recorded approval; never an
   agent, never `cleanup.sh`).** Because `runtime` sets `skip_destroy = true` (section 14.7), the
   destroy of step 3 leaves every revision of the six `scholarchain-<environment>-<role>` families
   ACTIVE; `cleanup.sh` prints their count (`INVENTORY ecs ... active-revisions=N`). After the
   `runtime` destroy has been applied and the services no longer exist, the human, from their own
   terminal, lists them with the read-only command of step 4, reviews the list, then for each
   listed ARN runs the ECS deregistration (`aws ecs deregister-task-definition --task-definition
   <arn>`; the revision becomes INACTIVE) and, once all are INACTIVE, the permanent deletion
   (`aws ecs delete-task-definitions --task-definitions <arn> ...`, at most 10 per call [U]). Both are
   irreversible, so a rollback to those revisions is impossible afterwards. Before the end of the
   course this step is optional: retained revisions have no charge [U]. No script automates it (the
   guard blocks `deregister-` and `delete-` operations for every agent).

### 14.11 Human-only steps (after a recorded approval; never by an agent)

1. Plan in the `PLANNING.md` section 3 order with the private variable file; review against
   `PLANNING.md` section 5 and section 14.2; record the checksums.
2. Apply `data`, then plan and apply `neptune` (network part first; the cluster only in an approved
   window), `runtime` (desired 0), `workflow`, `observability` (if wanted).
3. Identity's default `table_prefix` and `vector_bucket_name` already name the `data` stores
   (IR12-3), so no override is set for the course environment; later set
   `neptune_cluster_resource_id` and re-plan `identity` (section 13.10 step 4).
4. AG-09 window: upload the Hadoop jar, its configuration and the raw inputs; check the jar manifest
   (section 14.4); plan `emr-run` with `stage = "hadoop"`; apply (the launch); start the watch
   (`run-bounded-pipeline.sh`); destroy `emr-run` afterwards.

### 14.12 Cost table (us-east-2)

| Item | Price | Status | Estimate |
|---|---|---|---|
| EMR node-hour, m5.xlarge (EC2 + EMR fee + public IPv4 + EBS) | $0.2554 | **verified**: Phase 6 Pricing API, report I1 (section 2); not re-verified in Phase 12 | 2 nodes $0.51/h; 4 nodes (scaling maximum) $1.02/h |
| Public IPv4 address | $0.005/h | **verified**: Phase 6 Pricing API (section 2) | option A client |
| Fargate | about $0.0405 per vCPU-hour, $0.0044 per GB-hour | [U] | one task per role at the default sizes: about $0.20/h; 0 at desired 0 |
| Interface endpoints | about $0.01 per endpoint per AZ-hour, plus per GB | [U] (section 13.4) | 6 in 1 AZ: about $0.06/h |
| Neptune db.t4g.medium | not read | [U]; bounded by the db.r5.large example of $0.348/h [V10] (section 10.2) | under $0.35/h; free trial eligibility unknown |
| Neptune storage, I/O, backup | about $0.10/GB-month, $0.20 per million I/O | [V10] (N. Virginia, section 10.2) | negligible |
| DynamoDB on demand | about $0.625 per million writes, $0.125 per million reads; PITR about $0.20/GB-month | [U] | under $0.01 per test window |
| S3 Vectors | $0.06/GB-month, $0.20/GB PUT, $2.50 per million queries | [V10] (N. Virginia) | about $0.01/month for 8,000 vectors (section 11.3) |
| ECR storage | about $0.10/GB-month | [U] | under $0.50/month for 20 images |
| CloudWatch Logs | about $0.50/GB ingested, $0.03/GB-month | [U] | cents per window |
| CloudWatch alarms, dashboard | about $0.10 per alarm-month; about $3 per dashboard-month (some free) | [U] | about $0.70-$0.90/month for 7-9 alarms; dashboard $0-$3/month |
| Step Functions standard | about $0.025 per 1,000 transitions | [U] | about $0.01 per watched run |
| SQS | per request after a free allowance | [U] | $0 idle |
| Secrets Manager secret | about $0.40 per secret-month | [U] | $0.40/month |
| Cloud Map private namespace (Route 53 hosted zone) | about $0.50/month | [U] (section 13.5) | only with ingress |
| **A forgotten runtime window** (6 tasks + 6 endpoints + Neptune) | | [U] | **about $0.61/h, $14.6/day: past the $25 project budget in under two days** |

No Pricing API was used (work order). Every [U] price is checked by the human on the AWS pricing
pages before the approval that enables it. **Phases 14-16:** the per-window estimates (quantities,
startup, retries, idle time, cleanup, contingency, approval points) and the total against the $25
project limit are in `COSTS.md` (H13-11).

### 14.13 Unresolved items and human decisions (I12-2)

| ID | Item |
|---|---|
| HD-9 | **Decided (H12-E4):** scratch expiry is not implemented in `base`, which stays byte-identical to `ec051a6`; if ever needed, a later reviewed change outside the live lifecycle resource. Versioning stays off unless a persistent environment needs it |
| HD-10 | Neptune client option (section 14.5; recommendation D, fallback A) |
| HD-11 | Watch-only state machine (built) versus a launching state machine (needs RunJobFlow, PassRole, keep-alive) |
| HD-12 | Hadoop jar `Main-Class` and the step arguments: confirmation by hadoop-engineer (arguments) and build-engineer (manifest) before the AG-09 window |
| HD-13 | Approve `applications = ["Hadoop", "Spark"]` for the graph stage (the only Phase 6 plan difference) or ask for a graph-only `["Spark"]` |
| HD-14 | **Done in IR12-3** (H12-E3, I12-4 sections A-C): identity defaults follow the `data` names; the Step Functions policy is DescribeStep only; also M1 (DescribeRepositories, DescribeVpcEndpoints), M2 (ListBucket; since IR12-5 unconditioned on the run bucket, item O-1 in section 16, H12-E4) and m5 (log ARN form). Awaits re-review and a plan. |
| HD-15 | Task sizes (section 14.7) and the six-role consolidation |
| HD-18 | The `phase` default tag on the immutable S3 Vectors indexes (section 14.10): keep `phase` in `data`'s `default_tags` and never change it while the indexes exist, or move it to the non-index resources |
| E-1 | `aws-sdk:emr:describeStep` integration name, response shape and the `aws:ResourceTag/project` condition on DescribeStep [U] |
| E-2 | `neptune_query_timeout` in both parameter group types; family `neptune1.4` for the chosen engine [U] |
| E-3 | Managed scaling limits exclude the primary; deleting the policy of a terminated cluster [U] |
| E-4 | Fargate CPU and memory combinations; awslogs, secret injection and image pull through the interface endpoints on platform 1.4.0 [U] |
| E-5 | SWO-1 prerequisites for any desired count above 0: the `aws` backend, the deployed configuration file in the image, `auth.keys-env` |

## 15. Operational scripts (work orders I12-3, I13-2; decisions H12-B, H13-2..H13-7)

Ten scripts, a shared library (`scripts/lib/common.sh`), a stdlib manifest validator
(`scripts/lib/manifest_validate.py`) and the experiment manifest schema
(`scripts/schemas/experiment-manifest.schema.json`, examples in `scripts/schemas/examples/`)
under `scripts/`. **None of them has been run against AWS, Docker or Terraform by an agent.**
The agent ran only `bash -n`, `--help`, `--dry-run` and argument-refusal paths, and only for the
scripts the guard lets infra-engineer execute. Each script's full contract (arguments, steps,
exit codes) is in its own `--help`, which prints the header comment. Section 15.4 is the
reproduction reference (command lines, environment variables, approval points, evidence,
rollback) that README Phase 13 asks for; section 15.5 is the approved deployment path.

### 15.1 Who runs what

| Script | Runs it | Touches | Never does |
|---|---|---|---|
| `plan.sh` | the human, or the approved read-only planning session | `terraform init` and `plan` of one root; `sts get-caller-identity` | apply (no code path); state commands; writing a plan inside the repository |
| `deploy.sh` | deploy-engineer or the human, after a recorded approval (guard: deploy-engineer only) | `sbt dockerLocal`, docker tag and push, ECR, ECS update to a Terraform-registered revision (HD-16) | Terraform of any kind; registering task definitions (HD-16); `latest` tags; a deploy from a dirty tree or a non-HEAD SHA; a deploy before SWO-1; an unscanned image without a recorded approval |
| `rollback.sh` | deploy-engineer or incident-responder (guard), or the human | ECS update-service to an existing revision | Terraform; registering or deregistering revisions; deleting images or data; desired-count changes |
| `smoke-test.sh` | deploy-engineer or the human after a deploy; anyone with `--target local` | HTTP requests to the ingress (or a local server); read-only ECS describes | any infrastructure change; printing the API key |
| `run-bounded-pipeline.sh` | experiment-engineer or the human, after a recorded approval with a cost cap | Step Functions start, describe and stop of its own watch; read-only EMR and S3; optional download | launching, resizing or terminating EMR (the human's `emr-run` apply and destroy do that) |
| `cleanup.sh` | **the human only** (guard blocks every agent; the script refuses agent markers itself) | destroy plans, then applying exactly those saved plans | deleting S3 objects or ECR images; deleting state files; deleting without a listing and its checksum |
| `check.sh` | anyone (agents: `--help` and `--dry-run`; a full run is the orchestrator's or the human's) | local gates only: agent files, hook and script syntax, manifest schema, `sbt -batch check`, `terraform fmt` and backend-disabled `init` + `validate` (H13-10) | AWS calls; state; credentials; `plan` |
| `package.sh` | the human or build-engineer's approved session (Docker prerequisite, H13-5) | `sbt packageJobs`, `SCHOLARCHAIN_IMAGE_TAG=<sha> sbt dockerLocal`, a package manifest | pushing (ECR push stays in deploy.sh); a dirty tree; installing Docker |
| `run-experiment.sh` | experiment-engineer or the human, `--execute` only with a manifest-bound approval | one allow-listed operation mapped to a fixed command (smoke-test.sh, run-bounded-pipeline.sh, or its bounded query-load function) | any command string from the manifest; capacity changes; running without `--execute` |
| `archive-evidence.sh` | anyone with the source files | a new, redacted, read-only evidence folder | uploading (prints the S3 command only, H13-3); raw plans, state, credentials, binaries; symbolic links of any name or target, including a symlinked `raw/` under `--experiment-dir` (refused, exit 3; I13-4) |

### 15.2 Shared conventions (`scripts/lib/common.sh`)

- `set -Eeuo pipefail` and an ERR trap: any unexpected failure prints `STEP <step> FAIL exit=<code>`.
  Bash 4 or later is required: macOS `/bin/bash` 3.2 is refused with exit 4.
- Markers: `STEP <name> BEGIN|OK|SKIP|FAIL exit=<code> <reason>` and a final `RESULT <script> OK|FAIL`.
  Under `--dry-run`, OK lines carry `[dry-run]`.
- Usage errors (exit 2, repair IR12-1 of T12-1 D2/D3) end like every other failure: `STEP <step>
  FAIL exit=2 usage error: <reason>` and `RESULT <script> FAIL exit=2 step=<step>` on standard
  output, the reason and the help text on standard error. A usage error after a step began names
  that step; one during argument parsing, before the first step, names `main`. Only `--help` and
  `--list-order` end without a `RESULT` line.
- Every command is printed before it runs (`RUN:`), or only printed (`DRY-RUN:`). The output of a
  failing command is printed as evidence.
- Redaction: account IDs are redacted as in `scripts/emr-*.sh` (a run of exactly 12 digits). Secret
  literals registered by a script are redacted too (the smoke-test API key).
- Exit codes: 0 success; 1 a command or verification failed; 2 usage error; 3 refused by policy;
  4 prerequisite not met; 5 review flag (plan.sh); 6 a time bound was reached.
- **Approval references (review R-P12-1 n4).** `--approval-ref` (deploy.sh, run-bounded-pipeline.sh)
  and `--allow-unscanned-image` (deploy.sh) must name an **existing** recorded approval file:
  a repository-relative path starting with `docs/agent-runs/`, with no `..`, `.` or `//` segment and
  no absolute path; `[ -f <repository>/<ref> ]` must be true, and the file's real folder (symlinks
  resolved) must still be inside `docs/agent-runs/`. The file is not read or printed. Any other
  value is a usage error (exit 2). The human records the approval under `docs/agent-runs/` before
  the run.
- **Approval symlinks (IR12-4, T12-2 F1).** The file itself is resolved, not only its folder: its real path must be inside the real `docs/agent-runs/`, and no symlink is accepted at all (`docs/`, `docs/agent-runs/`, any component under it, or the file), each a usage error (exit 2).
- **What the approval check proves (review R-P12-2 n-D).** `sc_check_approval` proves only that the
  referenced file exists inside `docs/agent-runs/` (no symlinks). It does not read the file, so it
  validates neither its content nor its authorship: any file there passes, and the orchestrator may
  also write `docs/agent-runs/**`. The human confirms that the referenced record is the approval
  for that run.
- Test overrides: `SCHOLARCHAIN_TF_DIR` (plan.sh, cleanup.sh) points at another Terraform tree, and
  mock commands go first on `PATH`. The tests are T12-1 (test-engineer).

### 15.3 Script notes and open items

- **plan.sh.** It prints the full plan and saves it as `<root>-<UTC>.plan.log`, with the show text
  in `.plan.txt`. It also prints `PLAN-COUNTS` and `PLAN-SHA256`. A destroy or replace of a stateful
  type (S3 bucket, DynamoDB table, Neptune cluster or instance, S3 Vectors bucket or index, ECR
  repository, secret, and since IR12-1 (T12-1 D1, decision O12-5) SQS queue and CloudWatch log
  group, which hold in-flight messages and evidence logs) prints `STATEFUL-DESTROY-OR-REPLACE` and exits 5. It refuses an environment
  that names an apply (`TF_CLI_ARGS*`, variable names containing APPLY or AUTO_APPROVE, TF_* values
  naming apply, destroy or auto-approve). It refuses a root whose dependencies have no local state
  (exit 4), following PLANNING.md. The JSON form of the plan is never written, because it can hold
  sensitive values. The checksum procedure is PLANNING.md section 4.
- **plan.sh, root `base` (review R-P12-1 m1).** The live `base` root is reused, so for `--root base`
  **any** change of **any** resource type (create, update in place, destroy, replace, move, import,
  a data read during apply, or a change to outputs) prints one
  `BASE-CHANGE address=<address> action="<action>"` line per address and exits 5. A plan with
  non-zero counts but no parsed address prints `BASE-CHANGE counts ...` and also exits 5. Only
  "No changes." passes (PLANNING.md section 3 step 1 stop condition). Every other root keeps the
  stateful-type rule above.
- **plan.sh, outputs-only plans (IR12-4, T12-2 F2; text form [U]).** A plan text with `Changes to Outputs:` but no `Plan:` or `No changes.` line counts as add=0 change=0 destroy=0 and prints `OUTPUTS-CHANGE`: exit 0 for other roots, `BASE-CHANGE address=outputs` and exit 5 for `base`; a text with none of the three markers still fails closed (exit 1).
- **Leftover state of a destroyed root (review R-P12-1 n2; plan.sh and cleanup.sh).** Both scripts
  treat a root as applied when its `terraform.tfstate` is non-empty; they never read state
  contents. A root the human destroyed can keep a non-empty state with no resources and no outputs,
  so it still counts as "applied": a dependent plan then fails at its remote-state read or at a
  variable without a default, and cleanup.sh plans its destroy again (emr-run fails at its
  required run variables). Both fail closed. The human then passes the missing values with
  `--var-file` (plan.sh) or `--root-var-file ROOT=FILE` (cleanup.sh), or skips that root. No
  state-reading logic was added.
- **deploy.sh, SWO-1 (implemented by Sv13-1; gate updated by I13-2).** The Phase 10 refusal is
  gone, so the gate now checks the new state at three points, each exit 4 when not met:
  (1) step `prerequisite-swo1`, before any AWS call: "backend aws is not wired" is absent from
  `modules/services/src/main` (its return would be a regression) and the deployed configuration
  source `modules/services/src/main/resources/scholarchain/services/application.aws.conf` sets
  `backend = "aws"`, `keys-env = "SCHOLARCHAIN_API_KEY_HASHES"` and `credentials = "container"`;
  (2) step `task-definitions` (read-only, before build and push): for every role with a desired
  count above 0, the Terraform-registered revision carries the docker label
  `org.scholarchain.services-backend-ready = "true"` and `org.scholarchain.git-sha = <git sha>`;
  (3) step `prerequisite-image` (after build, before push): the built image's
  `/app/config/application.conf` sets the same three values (B13-2 stages it there).
  **Step order (I13-4, review R-P13 m1):** `arguments`, `source-tree`, `prerequisite-swo1`,
  `tools`, `aws-context`, `prerequisite-endpoints`, `task-definitions`, `build`,
  `prerequisite-image`, `push`, `update-services`, `wait-stable`, `verify`, `record`. A deployment
  refused at `task-definitions` has built nothing and pushed nothing to ECR. The architecture
  lookup stays in `prerequisite-image`, because it needs the built image.
  `runtime` writes both labels from `services_backend_ready` and `image_tag` (`ecs.tf`; output
  `services_backend_ready`), so deploy.sh can never start tasks that the human's reviewed apply
  did not confirm (graph run loaded and ACTIVE), even though deploy.sh sets desired counts
  itself. The labels are read from `describe-task-definition` (no tag call, no new grant). A
  change of `services_backend_ready` changes the container definition, so it registers a new
  revision (the old one stays ACTIVE, `skip_destroy`).
- **deploy.sh, approval binding (I13-2).** `--runtime-plan-sha256 <64-hex>` is required: the
  `PLAN-SHA256` of the reviewed `runtime` plan the human applied with `image_tag` = `--git-sha`.
  The `--approval-ref` file must contain that checksum and the full Git SHA verbatim (searched
  with fixed strings, never printed); otherwise exit 3. The build sets
  `SCHOLARCHAIN_IMAGE_TAG=<git sha>` (B13-2), so the local image is
  `scholarchain-services:<git sha>`. After the push it records `IMAGE-DIGEST <sha> sha256:...`
  (`ecr describe-images`), and `verify` requires every running task's `imageDigest` to equal it.
  The record (console and `--record-file`) holds Region, Git SHA, runtime plan checksum, approval,
  `approval-sha256` and `approval-state` (IN14-1, below), caller (account redacted), image and
  digest, scan status, and per role the verified task-definition ARN with its revision, desired
  and running counts. The binding check is `sc_approval_binding` in `scripts/lib/common.sh`.
- **deploy.sh, the untracked approval file (IN14-1, design P-A in
  `docs/agent-runs/phase-14/integrity-proposals.md`).** The approval names the Git SHA, and the
  runtime plan depends on `image_tag = <git sha>`, so the approval cannot be inside the commit it
  approves. The tree checks (step `source-tree`, and again after `sbt dockerLocal` in step
  `build`) therefore accept **exactly one** status entry: the approval file itself, untracked, at
  the `--approval-ref` path that `sc_check_approval` validated. The rule is `sc_tree_check` in
  `scripts/lib/common.sh`: `git status --porcelain=v1 -z --untracked-files=all` must print nothing
  or exactly `?? <approval-ref>`, compared byte for byte. `-z` gives raw paths (no quoting or
  escaping); `--untracked-files=all` is **required**, so that git names the file and never only
  its folder (a folder entry such as `?? docs/agent-runs/phase-14/` does not equal the path and is
  refused, so the check fails closed). Refused with exit 3: any modified, staged, deleted or
  unmerged tracked file (the approval file too, when it is tracked and modified), rename and copy
  entries, a second untracked entry, a folder entry, and any path other than `--approval-ref`.
  With an empty status the approval must be tracked and unchanged (`tracked-clean`); an approval
  that is neither listed nor tracked (for example ignored) is refused, because its state cannot be
  proven. A failing `git status` stops the step (exit 1 at `source-tree`, exit 3 after the build).
  Refused entries are printed as `PORCELAIN <shell-quoted entry>`. The `source-tree` OK line prints
  `approval-state=untracked|tracked-clean` and `approval-sha256=<sha256 of the file>`; the record
  repeats both. After the build the state and the SHA-256 must be unchanged (exit 3). Unchanged
  safeguards: `--git-sha` = HEAD; the approval contains the full Git SHA and the PLAN-SHA256, which
  must equal `--runtime-plan-sha256`; the path, symlink and real-path rules of
  `sc_check_approval`; the readiness labels; the step order. The human commits the approval file
  afterwards with the phase evidence; `shasum -a 256 <approval file>` on the committed file must
  equal `approval-sha256` in the deployment record.
- **deploy.sh, whole-string argument checks (review R-P14-1 M1, m2, n1; work order IN14-2).**
  `--git-sha`, `--runtime-plan-sha256`, `--approval-ref`, `--allow-unscanned-image` and
  `--environment` are checked as whole strings in bash (`sc_is_lower_hex`,
  `sc_is_approval_ref_shape` and `sc_check_environment` in `scripts/lib/common.sh`), never only
  line by line with `grep`. A value with a newline is refused, so it cannot split the
  fixed-string binding search into several patterns, and it cannot add lines to the STEP output
  or the record. `sc_approval_binding` itself refuses (exit 3) a plan checksum that is not exactly
  64 lowercase hex characters, or a Git SHA that is not exactly 40, before it searches the file.
  In step `build`, the binding runs again before the tree recheck, which also requires an
  unchanged approval SHA-256 (m2). Refusal messages count a rename or copy entry once (n1).
- **Residual risk: index flags can hide a change to a tracked approval (review R-P14-1 m3).** When
  the approval file is tracked, `git status` does not report a modification if the index entry has
  the skip-worktree flag (`git update-index --skip-worktree`) or the assume-unchanged flag
  (`git update-index --assume-unchanged`). `sc_tree_check` then sees an empty status and reports
  `tracked-clean` for a file whose content differs from the commit. The binding check still reads
  the file on disk, so it must contain the plan checksum and the Git SHA. The recorded
  `approval-sha256` is the hash of the file on disk, which can differ from the committed blob.
  Before a deployment, the operator runs `git ls-files -v -- <approval-ref>` (and, for the whole
  tree, `git ls-files -v | grep -E '^(S|[a-z]) '`). An `S` tag means skip-worktree, and a
  lowercase tag (for example `h`) means assume-unchanged. Either one must be cleared
  (`git update-index --no-skip-worktree` or `--no-assume-unchanged`) and the tree checked again
  before deploying. deploy.sh does not check these flags.
- **rollback.sh has no clean-tree check (IN14-1 item 4).** It checks `--approval-ref` with
  `sc_check_approval` only and never runs `git status`, so an untracked approval file never blocks
  it; there is nothing to change there.
- **deploy.sh, HD-16 (decided, H12-E3 item 4; H12-E5).** Task-definition registration is
  **exclusively Terraform-managed**. The `identity` deployment role gets **no**
  `ecs:RegisterTaskDefinition`, `iam:PassRole`, `ecs:TagResource` or `ecs:ListTagsForResource`. It
  does get `ecr:DescribeRepositories` and `ec2:DescribeVpcEndpoints` (IR12-3, review R-P12-1 M1),
  so the `aws-context` and `prerequisite-endpoints` steps work under it. Consequences:
  - deploy.sh never registers a task definition (review R-P12-2 m-A, H12-E5). In the
    `task-definitions` step, each role's current revision must already run `<repository>:<sha>`,
    registered by the human's reviewed `runtime` plan and apply with `image_tag` = the Git SHA.
    Otherwise the step refuses with exit 4 (`PREREQUISITE: ...`), naming that apply. The step is
    read-only (`describe-task-definition` only) and runs before `build` and `push` (I13-4, review
    R-P13 m1), so a refused deployment has built and pushed nothing and updated no service.
  - **Phase 13 implications.** An automated deploy sequence is: (1) build and push the image by
    Git SHA; (2) a human-reviewed `runtime` plan and apply with that `image_tag` (Terraform stays
    the single registrar of task definitions, so there is no drift between Terraform and ECS);
    (3) deploy.sh to set the desired counts and verify (it finds the tag already pushed and the
    revision already registered). Any CI automation of step 2 needs a separate human decision.
  - Changes made outside Terraform still show up in the next `runtime` plan (HD-5): deploy.sh
    sets desired counts (and the task definition, which must already be the Terraform-registered
    one); rollback.sh changes only the task definition of a service, to an existing ACTIVE
    revision, and never a desired count (SWO-10 n-G).
- **rollback.sh and retained revisions (H13-8, SWO-9).** With `skip_destroy = true` (section
  14.7) earlier revisions stay ACTIVE after a `runtime` apply with a new `image_tag`, so
  `--to-git-sha` finds them by walking back at most `--max-lookback` revisions. Its exit-4 message
  now says when raising `--max-lookback` can help (revisions below the searched window exist) and
  when it cannot (the whole history was searched: the revision is INACTIVE, deregistered by the
  human under section 14.10 step 5, or was never registered; then only a reviewed `runtime` plan
  and apply with that `image_tag` registers one, HD-16). The image must also still be in ECR.
- **deploy.sh dry run and jq (SWO-10 n-E).** The dry run parses the placeholder task definition
  with `jq` (step `task-definitions`), so `--dry-run` now checks that `jq` is on PATH (exit 4
  without it) and skips only git, sbt, docker and aws.
- **cleanup.sh inventory (O13-4).** The list run also counts the ACTIVE revisions of the six
  task-definition families (`aws ecs list-task-definitions --family-prefix ... --status ACTIVE`,
  read-only) and prints the total; it never deregisters or deletes them (section 14.10 step 5).
- **Console redaction and checksums (SWO-11 m1, H13-7).** `sc_redact` replaced every run of
  exactly 12 digits bounded by non-digits, which altered SHA-256 values on the console whose digits
  happen to form such a run between hex letters (the Phase 12 network plan hash). The boundary is
  now "not a hexadecimal character", so no checksum, digest or Git SHA is altered; account IDs in
  ARNs, ECR hosts, JSON and plain text are still redacted. Residual: an account ID written
  directly against a letter a-f would not be redacted; no AWS identifier is written that way [U].
  The `.tfplan.sha256` files stay unredacted and authoritative. SWO-11 n1: the A12-1-rerun
  remark that the storage-it console hash was altered does not hold (its digit run is 14 long,
  which the old rule never matched); no authoritative value was affected either way.
- **deploy.sh, unscanned images (review R-P12-1 n3).** A scan status of `FAILED` or `UNSUPPORTED_IMAGE` (the image was not scanned) is refused with exit 3
  unless `--allow-unscanned-image <recorded approval>` is given; the approval is checked like
  `--approval-ref`, printed as `SCAN-UNSCANNED <sha> status=<status> approval=<ref>` and written
  into the deployment record.
- **smoke-test.sh.** The HTTP API deliberately routes no `/healthz`, `/readyz` or `/metrics`
  (section 13.5, H12-A15). For `--target aws` the script therefore asserts **404** for them, and
  takes liveness and readiness from the authenticated query and the ECS running counts. For
  `--target local` it asserts 200 `ok`, 200 `ready` and 401. The key needs the scopes query and
  read. Its first command switches shell tracing off for the whole run, so an inherited
  `SHELLOPTS=xtrace` or `bash -x` cannot print the key (IR12-1, T12-1 D4); if tracing is on again
  when the key is about to be read, it refuses with exit 2.
- **run-bounded-pipeline.sh.** It runs one stage per invocation: `hadoop` (AG-09), then the
  human-run local entity resolution and the `emr-run` graph apply, then `graph`. The cost bound uses
  the verified Phase 6 m5.xlarge rate and refuses any other instance type.
  **Cluster bound (review R-P12-1 m3).** The worst case is computed from the cluster's own bound,
  not from the watch: provisioning allowance 15 min [U] + the stage's step bound (emr-run defaults:
  hadoop 3,610 s, graph 2,820 s) + the cluster's idle auto-termination timeout (read from the
  cluster, 900 s by default) + `--termination-timeout-minutes` as the shutdown allowance, at
  (primary + max(core, managed scaling maximum)) nodes. When the run's variable file changed the
  step bounds, the human passes `--cluster-bound-minutes 10..240`, which replaces the provisioning
  allowance and the step bound together and is printed as "explicit". The script prints
  `CLUSTER-BOUND minutes=...` and `COST-BOUND ... worst-case=$... cap=$...`, and refuses with exit 3
  when the worst case exceeds `--cost-cap-usd` or when `--max-duration-minutes` is below the
  cluster bound (the watch would end while the cluster can still bill). Under `--dry-run` both
  refusals are printed as `WOULD-REFUSE` only. Example (dry run, hadoop, 2 nodes, defaults):
  cluster bound 91 min, worst case $0.94 for 111 min; `--max-duration-minutes` must be at least 91.
- **cleanup.sh.** It lists first and stops, printing a `CLEANUP-PLAN-SHA256` of the manifest of
  saved destroy plans. A second run with `--confirm-plan-checksum` applies exactly those plans,
  within 60 minutes, from a terminal. It refuses `base` while its bucket holds objects and
  `runtime` while ECR holds images, because emptying them is data deletion outside any plan.
  The manifest age check (review R-P12-1 n1) tries GNU `stat -c %Y` first and BSD `stat -f %m`
  second; each result must be an integer, otherwise the script refuses with exit 3 (fail closed on
  any other `stat`).
- **plan.sh, plan record (I13-2, H13-7).** Step `record` writes `<root>-<UTC>.plan-record.txt`
  (private, mode 0600, the full target account) and `<root>-<UTC>.plan-record.redacted.txt`
  (account redacted, for `docs/agent-runs/`) in `--plans-dir`: PLAN-SHA256, commit SHA and tree
  state, Region, target account (from the caller ARN; no extra AWS call), caller ARN, counts,
  variable file names, `IAM-CHANGE` per created, updated, destroyed or replaced `aws_iam_*`
  address with `IAM-ACTIONS` (the `service:Action` strings in that resource's plan block;
  heuristic, condition keys such as `aws:SourceAccount` can appear), and `STATEFUL-ACTION` per
  stateful-type address with any action. It is written before the exit-5 review flags, so a
  flagged plan still has its record. The console shows the redacted record only; the redaction
  keeps every 64-hex checksum intact (SWO-11 m1).
- **smoke-test.sh, idempotency (I13-2).** The authenticated query now carries a fresh
  `Idempotency-Key` (`smoke-<UTC stamp>-<16 random hex>`, not a secret). Step `idempotency`
  replays it with the same body (the first status, `Idempotent-Replayed: true`, the same queryId
  or jobId; a retryable `IDEMPOTENCY_IN_PROGRESS` is retried every 3 s within the total bound),
  then sends the same key with a different body and expects `409 IDEMPOTENCY_CONFLICT` with
  `retryable: false` (the OpenAPI `IdempotencyKey` parameter, 24 h retention). Health,
  readiness, 401, bounded query, evidence and revision checks are unchanged.
- **run-bounded-pipeline.sh, run record (I13-2, HD-12).** Step `record` prints (and with
  `--record-file <new file>` writes, redacted) the cluster's `scholarchain:*` tags (run IDs, jar
  key and SHA-256, config key, code version, input count), `ENTRY-POINT` (step jar, artifact jar,
  Main-Class: the class after `hadoop jar <jar>` or after `--class`) and `ENTRY-ARGS` (the main
  step's full argument list), the run manifest (`RUN-ID`, `DATASET-SNAPSHOT` per input, parent
  run IDs, parameters, its SHA-256; read with `aws s3 cp ... -` to standard output) and the
  `OUTPUT` locations. A missing completion object still gets its record before the exit 1.
- **cleanup.sh, preservation (I13-2).** New list-run step `preservation` (and the same lines at
  the start of the delete step) prints `PRESERVE` lines: every root's state file is kept, plans
  and logs stay in `--plans-dir`, the runtime and workflow log groups are deleted with their roots
  (export first with archive-evidence.sh), repository reports are never touched, ECS revisions
  stay ACTIVE; and `ROLLBACK none`. After each destroyed root the delete run prints
  `STATE-PRESERVED <root>` (or a warning). The O13-4 inventory is unchanged and verified by
  reading: read-only `ecs list-task-definitions --status ACTIVE` per family, the total printed,
  nothing deregistered.
- **Executable bit.** The Write tool creates files with mode 0644. The human runs `chmod +x
  scripts/plan.sh scripts/deploy.sh scripts/rollback.sh scripts/smoke-test.sh
  scripts/run-bounded-pipeline.sh scripts/cleanup.sh scripts/check.sh scripts/package.sh
  scripts/run-experiment.sh scripts/archive-evidence.sh` (Git records the mode). Until then,
  invoke them as `bash scripts/<name>.sh`. run-experiment.sh invokes the scripts it delegates
  to as `bash <script>`, so it does not depend on the bit.
- **No `timeout` command.** macOS has no `timeout(1)`. Every bound uses `sc_with_timeout`
  (`scripts/lib/common.sh`): the command runs in the background, a watcher sends SIGTERM at the
  bound and SIGKILL 10 s later, and exit status 143 or 137 maps to exit 6. (The EMR steps' own
  `timeout` runs on the cluster's Linux nodes, not on the operator's machine.)

### 15.4 Reproduction reference (README Phase 13: commands, variables, approvals, evidence, rollback)

Environment variables are named only; values never go into the repository. Common to all
scripts: `TMPDIR` (scratch), `PATH` (bash 4+ first). AWS credentials, where used, are the
caller's own session (the human's, or the approved read-only planning profile for plan.sh);
`AWS_PROFILE` may select it. Under `--dry-run` no script calls AWS, Docker, sbt or Terraform.

| Script and command line | Environment variables (names) | Human approval points | Evidence generated | Rollback behaviour |
|---|---|---|---|---|
| `scripts/check.sh [--skip-sbt] [--skip-terraform]` | none required; AWS credential variables are unset for the Terraform gates | none (local) | console STEP lines; sbt test reports; `.claude/.last-test-run` through markTestRun | nothing to roll back (read-only except build output) |
| `scripts/package.sh [--jobs-only] [--evidence-dir <new>]` | `SCHOLARCHAIN_IMAGE_TAG` is set by the script itself; `DOCKER_HOST`, `DOCKER_CONTEXT` select the daemon | Docker installation (H13-5) | `target/package-evidence/<sha>-<UTC>/package-manifest.txt` and `SHA256SUMS` (jar SHA-256, size, Main-Class; image tag, ID, architecture) | local only: remove the local image or the target folder; nothing remote changed |
| `scripts/plan.sh --root <root> --plans-dir <private> [--var-file <private tfvars>]` | `AWS_PROFILE` (read-only planning profile); refuses `TF_CLI_ARGS*`, any `*APPLY*` or `*AUTO_APPROVE*` variable | the human reviews the plan and signs its PLAN-SHA256 (record under `docs/agent-runs/`); applying is human-only (D2) | `.tfplan`, `.plan.log`, `.plan.txt`, `.tfplan.sha256`, `.plan-record.txt` (private), `.plan-record.redacted.txt` (publishable) | a plan changes nothing; discard the plan file |
| `scripts/deploy.sh --environment course --git-sha <sha> --desired-counts ... --approval-ref <ref> --runtime-plan-sha256 <sha256> [--record-file <file>]` | `AWS_PROFILE` (deployment role); `DOCKER_*` | recorded approval naming the commit and the runtime plan checksum; `--allow-unscanned-image` and `--allow-critical-findings` need their own approval | DEPLOYED, VERIFIED, IMAGE-DIGEST, SCAN-FINDINGS lines; `--record-file` (redacted) | ECS circuit breaker rolls a failed rollout back; otherwise `rollback.sh --to-git-sha <previous sha>` (ACTIVE revision kept by `skip_destroy`) |
| `scripts/rollback.sh --environment course --approval-ref <ref> --to-git-sha <previous sha> [--record-file <file>]` (or `--to-revision ROLE=N`) | `AWS_PROFILE` | recorded approval (deploy-engineer or incident-responder) | CHANGE and ROLLED-BACK lines, `--record-file` | roll forward again with deploy.sh (same approval rules). It does not check the readiness labels: a target revision registered with `services_backend_ready = false` (or before the labels existed) keeps the current desired counts |
| `scripts/smoke-test.sh --target aws --base-url <url> --environment course --git-sha <sha>` (or `--target local --base-url http://127.0.0.1:<port>`) | `SCHOLARCHAIN_SMOKE_API_KEY` (or the name given by `--api-key-env`; scopes query and read); `AWS_PROFILE` for the revision check | after a deploy, part of the deployment approval | console lines: HTTP status and trace per request, queryId, evidenceId, idempotency replay and conflict, REVISION lines | none needed (it changes no infrastructure; the query and its records are ordinary API use) |
| `scripts/run-bounded-pipeline.sh --stage hadoop\|graph --cluster-id <j-...> --environment course --approval-ref <ref> --cost-cap-usd <usd> --max-duration-minutes <n> [--record-file <new>]` | `AWS_PROFILE` (the human's session) | recorded approval with the cost cap; the human's `emr-run` apply launches the cluster | CLUSTER-BOUND, COST-BOUND, WATCH, STEP-STATE, RESULT-* lines; run record (tags, ENTRY-POINT, DATASET-SNAPSHOT, OUTPUT) | stops only its own watch; the human destroys `emr-run`; outputs are versioned by run label, so a failed run is ignored by the next stage |
| `scripts/run-experiment.sh --manifest <json>` (plan-only), then `--execute --approval-file <ref>` | the API key variable named by the manifest (query-load, smoke); `AWS_PROFILE` for delegated AWS reads | the approval file binds experiment ID, manifest SHA-256, approver, expiry and cost bound | `<outputDir>/<experimentId>-<UTC>/`: `run-record.txt`, `output.log`, `requests.csv` and `summary.txt` (query-load), `pipeline-run-record.txt` (pipeline-watch); read-only after the run | raw results are immutable; a failed run is recorded, never deleted; rerun with a new manifest or approval |
| `scripts/archive-evidence.sh --dest-root <folder> [sources] [--s3-destination s3://<bucket>/<prefix>/]` | none | an S3 upload would need `--upload-approved --approval-file`; this version still uploads nothing (H13-3) | `evidence-<UTC>-<sha12>[-label]/` with `sources/`, `ARCHIVE.txt`, `MANIFEST.sha256`; account IDs redacted, checksums intact; symbolic links (including a symlinked `raw/` under `--experiment-dir`) are refused with exit 3 (I13-4) | delete the new local folder before committing it |
| `scripts/cleanup.sh --i-am-the-human --environment course --plans-dir <new private>` then `--confirm-plan-checksum <sha256>` | `AWS_PROFILE` (the human's session) | the human only; interactive terminal; checksum of the listed plans; within 60 minutes | destroy plans and logs in `--plans-dir`, CLEANUP-PLAN-SHA256, INVENTORY, PRESERVE and STATE-PRESERVED lines | none: irreversible for the destroyed data; recovery is new reviewed applies and a reload from preserved evidence |

### 15.5 Approved deployment path (D2, HD-16, I13-2)

1. `scripts/check.sh` passes on the commit (the orchestrator's or the human's run).
2. The human commits; the tree is clean. `scripts/package.sh` builds the jars and the image
   `scholarchain-services:<git sha>` and writes the package manifest (Docker required, H13-5).
   It never pushes.
3. The human plans `runtime` with `image_tag = "<git sha>"`, **desired counts 0** and
   `services_backend_ready = true` only when the graph run is loaded and ACTIVE in that
   environment (`scripts/plan.sh --root runtime --plans-dir <private> --var-file <private>`),
   reviews the plan and the plan record (IAM and stateful summaries), records the PLAN-SHA256 and
   the commit SHA in an approval file under `docs/agent-runs/` (left **untracked**: it cannot be
   in the commit it names, IN14-1, section 15.3), recomputes the checksum and runs
   the reviewed apply of exactly that saved plan from their own terminal (human-only, D2; no
   script applies it). Registering a revision does not need the image to exist yet; with
   desired counts 0 no task tries to pull it. (Counts above 0 in this apply would start tasks
   before the push, which fail to pull and trip the circuit breaker.)
4. deploy-engineer runs `scripts/deploy.sh --environment course --git-sha <sha> --desired-counts
   ... --approval-ref <that approval file> --runtime-plan-sha256 <PLAN-SHA256> --record-file
   <file under releases/>` (`/deploy`). The tree must be clean apart from that one untracked
   approval file (section 15.3, IN14-1); the record holds its `approval-sha256` and
   `approval-state`. Before building anything it finds every role on the
   Terraform-registered revision and checks the readiness labels for each role it scales up
   (step `task-definitions`, read-only); then it builds, checks the image configuration, pushes the
   immutable tag (or finds it), records the digest, sets the desired counts and verifies revision,
   image tag and image digest of every running task (step order in section 15.3, I13-4).
5. The next `runtime` plan shows the desired counts deploy.sh set as drift (HD-5). The human
   either plans them into the variable file (no change) or keeps the documented drift.
6. `scripts/smoke-test.sh --target aws ...`; on failure `scripts/rollback.sh` (recorded approval)
   to the previous Git SHA, whose revision `skip_destroy` kept ACTIVE.
7. `scripts/archive-evidence.sh` collects the plan checksum and redacted record, the package
   manifest, the deployment record and the smoke output for `docs/agent-runs/`. The human then
   commits the approval file with the phase evidence and confirms that its `shasum -a 256` equals
   `approval-sha256` in the deployment record (the same pattern as `commit.txt`).
- **Unverified.** `bash -n` of `deploy.sh`, `rollback.sh` and `cleanup.sh` was blocked by the guard
  for infra-engineer (it blocks every agent from running those paths). They were reviewed by
  reading only.

## 16. Human decisions HD-1 to HD-18 (consolidated)

One table for every infrastructure decision recorded in sections 13.11, 14.13 and 15.3. "Needs
approval" means the human must decide before the item is relied on; "documented default" means
the code already holds a safe default that the human may simply accept. Costs are `[U]` unless
they cite the verified Phase 6 Pricing API rates (section 2). Nothing here has been planned or
applied.

| ID | Question | Recommendation | Cost implication | Unresolved verification | Approval |
|---|---|---|---|---|---|
| HD-1 | Confirm the ingress design (HTTP API, VPC link, Cloud Map; H12-A5)? | Keep `ingress_enabled = false` until C3, C5, C6, C7 are verified; then confirm | Hosted zone about $0.50/month plus per-request charges [U] (section 13.5) | C3 (`%2F`), C5 (Cloud Map SRV), C6 (`Authorization` forwarded), C7 (logging role), pricing [U] | Decided (H12-E5): ingress stays disabled until compatibility is verified |
| HD-2 | S3 Vectors endpoint (C1), model ARNs and budget (C2), Voyage fallback without egress (C10)? | C1: confirm at plan time (the lookup fails if absent); C2: approve exact ARNs and a budget before `model_invoke_enabled`; C10: accept Bedrock-only | Endpoint about $0.01/AZ-hour [U]; model use per token [U]; a NAT gateway (rejected) hourly [U] | C1 and C2 [U] | Decided (H12-E5): Bedrock-only for the course; verify endpoint availability and exact model ARNs before enabling model invocation; no paid model invocation authorized |
| HD-3 | Add the five missing required tags to the live `base` root? | No: leave `base` untouched | none (tags are free); about 20 in-place updates in the drift plan | none | Decided (H12-E5): `base` untouched |
| HD-4 | Enable the budget (`budget_enabled`) and activate cost-allocation tags? | Enable after checking existing account budgets | AWS Budgets: first budgets free [U] | existing account budgets (human check) | Decided (H12-E5, corrected by H12-G1; SWO-11 m3): the existing AWS budget is $25 MONTHLY ("ScholarChain Monthly Cost Budget", observed in A12-1; it alerts and is not a hard cap, H13-11); the total project spending limit is $25 including AWS and external APIs; no additional budget creation authorized |
| HD-5 | The deployment role can change ECS desired counts (no IAM condition key). Accept? | Accept, with the scripts' 0..2 bound and recorded approvals as the guard | each task about $0.025/h (0.5 vCPU, 1 GiB) to $0.05/h (1 vCPU, 2 GiB) at the section 14.12 Fargate rates [U] | none | Decided (H12-E5): residual accepted with the script bounds and explicit human approvals; the script bound is not an IAM-enforced limit |
| HD-6 | A `.gitignore` rule for private `*.tfvars` (keep `*.tfvars.example`)? | Yes; build-engineer owns `.gitignore` (today only `run.auto.tfvars` is ignored) | none | none | Decided (H12-E5): the private tfvars `.gitignore` rule goes through build-engineer; example files preserved |
| HD-7 | P7: plan permissions and remote-state migration (`REMOTE-STATE.md`)? | Keep local backends for the course (H12-A2); decide plan permissions with the read-only planning session | S3 state bucket and lock: cents per month [U] | REMOTE-STATE.md [U] items | Decided (H12-E5): local backends, no state migration |
| HD-8 | Interface endpoints in 1 AZ or 2 AZs? | 1 AZ (default) for the course | 6 endpoints: about $0.06/h in 1 AZ, $0.12/h in 2 AZs [U] (section 13.4) | PrivateLink price [U] | Decided (H12-E5): one-AZ interface endpoints |
| HD-9 | `base` scratch expiry and versioning? | **Decided (H12-E4):** scratch expiry not implemented in `base` (unchanged from `ec051a6`); a later reviewed change outside the live lifecycle resource, if ever needed. Versioning off for the course | none | none | Decided (H12-E4; unchanged by H12-E5); any future scratch expiry is an automatic deletion and needs approval |
| HD-10 | Neptune client for `StorageLoadMain` and `NeptuneIT`? | D (one-off Fargate task), fallback A (EC2 with public IPv4) for the first window | D: Fargate minutes [U]; A: instance [U] + public IPv4 $0.005/h (verified, Phase 6) | loader image (build-engineer) | Decided (H12-E5): option D (one-off Fargate loader task); any EC2 fallback needs separate approval |
| HD-11 | Watch-only state machine (built) or a launching one? | Watch-only (built; Step Functions role is DescribeStep only) | Step Functions about $0.01 per watched run [U] | `aws-sdk:emr:describeStep` name and condition key [U] (E-1) | Decided (H12-E5): watch-only Step Functions |
| HD-12 | Hadoop jar `Main-Class` and step arguments? | Confirmation by hadoop-engineer and build-engineer before AG-09 | none (a wrong value exits 2 before reading; the cluster then terminates) | jar manifest of the uploaded jar | Decided (H12-E5): hadoop-engineer and build-engineer verify the jar entry point and arguments before execution |
| HD-13 | `applications = ["Hadoop", "Spark"]` for the graph stage? | Approve (Hadoop is installed with Spark on YARN anyway [U]) | none expected [U] | EMR application dependency [U] | Decided (H12-E5): Hadoop plus Spark for the graph stage; unverified compatibility facts stay labelled |
| HD-14 | Identity follow-up: data-store defaults and Step Functions least privilege | **Done in IR12-3** (H12-E3), with M1, M2 (see O-1) and m5 | none (IAM is free) | rendered policies unverified until a plan; log ARN form [U] (m5) | Decided (H12-E3; unchanged by H12-E5); final review done; plan and live verification pending |
| HD-15 | Task sizes (section 14.7) and the six-role consolidation? | Accept as a starting point for Phase 15 | about $0.20/h for one task per role [U] (section 14.12) | Fargate size combinations [U] (E-4) | Decided (H12-E5): initial task sizes and the six-role configuration accepted |
| HD-16 | Task-definition registration by deploy.sh (RegisterTaskDefinition, PassRole, TagResource, ListTagsForResource)? | **Decided (H12-E3 item 4):** registration stays Terraform-managed; none of the four is granted; deploy.sh never registers a revision and refuses (exit 4) unless every service already runs the `runtime`-registered revision with the Git SHA image (section 15.3) | none | none | Decided (H12-E3; H12-E5): task-definition registration exclusively Terraform-managed |
| HD-17 | VPC-wide private DNS of the interface endpoints: document the operating rule, or admit the EMR groups? | Keep the documented rule (endpoints only in runtime windows, never during an EMR run); no new rules | none (endpoints already billed per hour when on) | whether default EMR calls logs, ecr or secretsmanager [U]; VPC-wide DNS behaviour [U] | Decided (H12-E5): separate EMR and runtime operating windows; admitting EMR groups would need separate approval |
| HD-18 | The `phase` default tag on immutable S3 Vectors indexes | Keep `phase` in `data`'s `default_tags` and do not change it while the indexes exist; `plan.sh` flags any replacement (exit 5) | a replacement would delete and re-embed vectors (Bedrock embedding cost [U]) | whether an index tag change is in place [U] | Decided (H12-E5): existing vector index tags retained; moving the tag would need approval |

Dependency-limited roots (H12-E5, H12-G1; SWO-10 n-F): for the six dependency-limited roots
(`neptune-it`, `emr-run`, `neptune`, `runtime`, `workflow`, `observability`), documented expected
counts are provisional evidence only and are never represented as actual plans; the professor's
acceptance gate is not claimed as satisfied; every remaining root gets a real, independently
reviewed plan before its eventual apply. Since Phase 13 this also holds again for `identity` and
`data`: their signed Phase 12 plans predate the Phase 13 code (section 17.6).

**Open item from IR12-3 (not an HD number):**

| ID | Item | Recommendation | Approval |
|---|---|---|---|
| O-1 | **Resolved (H12-E4, option A; IR12-5).** The IR12-3 M2 repair was a prefix-conditioned `s3:ListBucket`, which is not expected to make S3 return 404 for a missing object, because object requests carry no `s3:prefix` key (section 9.1, review R-P7 m3; STORAGE.md section 14 item 28). Now one unconditioned `s3:ListBucket` on the base run bucket ARN only, for query-api, query-worker, jobs-api and evidence-api (graph-api and explain-api none), as the loader roles hold (section 13.9). Trade-off: these four roles can list every object key name in the run bucket, not read other objects' contents. | Live AWS verification of the 404 behaviour remains required (SWO-4) | Decided (H12-E4; unchanged by H12-E5); final review done; plan and live verification pending |

## 17. Phase 13 changes (work order I13-1)

Authority: work order I13-1; decisions H13-1, H13-7, H13-8, H13-10, H13-11, H13-15, H13-16,
O13-3, O13-4 (`docs/agent-runs/phase-13/decision-register.md`); basis S13-1 (I1, I2, M1-M10),
S13-3, Sv13-1, St13-1, B13-2. **Nothing was planned, applied or deployed. No AWS request, no state
read, no credentials:** only `terraform fmt`, `init -backend=false` and `validate` (H13-10). No
documentation or registry server was available to the agent, so AWS facts stay `[U]` unless marked
`[EVID]` (earlier read-only observation) or verified (Phase 6 Pricing API).

### 17.1 What changed

| Item | Root or file | Change |
|---|---|---|
| M1 runtime environment | `runtime/main.tf`, `ecs.tf`, `variables.tf`, `outputs.tf` | reads `base` (bucket) and `neptune` (`neptune_enabled`, `port`, endpoint null-safe) besides `network` and `identity`; seven `SCHOLARCHAIN_STORE_*` variables per task (section 14.7); precondition: desired count above 0 needs the Neptune endpoint; outputs `task_store_environment`, `neptune_endpoint_set`; `services_backend_ready` text for SWO-1 |
| M5 Titan split | `identity` | `model_invoke_enabled` grants `generation_model_arns` only; new `query_embedding_enabled` (default false) grants the Titan V2 ARN only; a precondition stops an empty generation statement |
| H13-15 SQS | `data/iam.tf`, `data/main.tf`, `workflow` | the course embedding-ingest role gains `sqs:SendMessage`, `ReceiveMessage`, `DeleteMessage`, `ChangeMessageVisibility`, `GetQueueAttributes`, `GetQueueUrl` on the queue and DLQ (ARNs from `modules/naming`); `workflow` outputs the queue and DLQ ARNs and the DLQ URL; queue default visibility 900 s |
| H13-8 / SWO-9 | `runtime/ecs.tf`, `scripts/rollback.sh`, `scripts/cleanup.sh` | `skip_destroy = true`; rollback advice text; read-only ACTIVE-revision inventory; README sections 14.7, 14.10 step 5, 15.3 |
| H13-16 / SWO-11 m4 | `neptune` | family derived from `engine_version`; `parameter_group_family` default null with a mismatch precondition; timeout in the instance group only; both groups gated by `neptune_enabled`, `name_prefix` and `create_before_destroy`; output `parameter_group_family`; read-only lookup (section 14.5) |
| SWO-10 n-E | `scripts/deploy.sh` | dry run checks `jq` |
| SWO-10 n-F | README section 16, `PLANNING.md` sections 3 | full H12-E5 / H12-G1 provisional-evidence wording |
| SWO-10 n-G | README section 15.3 | rollback.sh changes the task definition only, never a desired count |
| SWO-11 m1 | `scripts/lib/common.sh` | `sc_redact` keeps hexadecimal tokens intact |
| SWO-11 m2 | `PLANNING.md` section 3 | foundation's first plan is outputs-only |
| SWO-11 m3 | README section 16 HD-4 | $25 MONTHLY AWS budget; $25 total project limit including external APIs |
| SWO-11 n2 | `data/iam.tf` | policy documents carry their role's count |
| SWO-11 n1, n3, n4 | README sections 15.3, 17.5; `PLANNING.md` section 5 | documented |
| H13-11 | `COSTS.md` (new) | Phases 14-16 window estimates against the $25 project limit |

### 17.2 Expected plan counts (provisional, from the code; not plans)

| Root | Defaults | Notes |
|---|---|---|
| `runtime` | 21 to add (unchanged) | needs `network`, `identity`, `base` and `neptune` state; `skip_destroy = true` on the 6 task definitions; with `neptune_enabled = false` the tasks get no endpoint variable |
| `identity` | 19 to add (unchanged) | no Bedrock statement with both flags false |
| `data` | 12 to add (unchanged) | +2 per enabled role; the ingest policy shows statement `EmbeddingQueueAndDeadLetterQueue` |
| `workflow` | 7 to add (unchanged) | visibility 900 s; 3 new outputs |
| `neptune` | **3 to add** (was 5) | +4 with `neptune_enabled`; +1 with the `data` loader role |

### 17.3 Validation run by the agent

`terraform fmt -check -recursive infra/terraform` and, for `runtime`, `identity`, `data`,
`workflow` and `neptune`, `terraform -chdir=<root> init -backend=false -input=false` then
`validate` (all exit 0, lock files unchanged); `bash -n scripts/lib/common.sh`. `shellcheck` is not
installed. `bash -n` of `deploy.sh`, `rollback.sh` and `cleanup.sh` is not run by agents (guard):
those three were reviewed by reading only.

### 17.4 Plan instructions for the human (separate approval; read-only planning session)

1. `identity` and `data` first (their Phase 12 signed plans are stale): `scripts/plan.sh --root
   identity ...` and `--root data ...` with the private variable files, as in `PLANNING.md`
   section 3 steps 4 and 6. Expected: identity 19 to add, data 12 to add (more with roles).
2. `workflow` after `identity` is applied (7 to add); check the three new outputs and
   `visibility_timeout_seconds = 900`.
3. Before the first `neptune` plan: the three read-only lookups of section 14.5 and record them.
   Then plan `neptune` (3 to add with defaults).
4. `runtime` only after `network`, `identity`, `neptune` (and the live `base`) have state; check
   `skip_destroy = true` on all six task definitions, the seven `SCHOLARCHAIN_STORE_*` names in
   `environment`, no `SCHOLARCHAIN_RAG_BEDROCK_*`, `secrets` by ARN only, desired counts 0.
5. Checksums: `PLANNING.md` section 4. The `.tfplan.sha256` file is authoritative; since SWO-11 m1
   the console `PLAN-SHA256` line keeps every digit, and both must agree before any apply.

### 17.5 Documented review notes (SWO-11 n1, n3, n4)

- **n1:** see section 15.3 (console redaction): the storage-it remark does not hold; no
  authoritative value was affected.
- **n3:** the ECS task trust (`identity/runtime-roles.tf`) scopes `aws:SourceArn` to
  `arn:aws:ecs:us-east-2:<account>:*`, not to the cluster. Accepted for the course: the roles are
  assumable only by ECS acting for this account in this Region, and the only cluster is
  `scholarchain-<environment>`. Narrowing it to `cluster/<name>` or `task/<cluster>/*` would need the
  exact SourceArn value ECS sends for task roles [U] and a reviewed identity change.
- **n4:** see `PLANNING.md` section 5.

### 17.6 Human approvals and decisions needed

- New reviewed plans of `identity` and `data` (the H12-G1 signed checksums no longer match the
  code); then `workflow`, `neptune`, `runtime` as each dependency is applied.
- The three Neptune lookups before the first `neptune` plan (H13-16).
- `query_embedding_enabled` and `model_invoke_enabled` stay false until a human budget approval
  (H13-2, H13-11).
- Each billable window of `COSTS.md`, separately approved (H13-11).
- The human-only revision deregistration of section 14.10 step 5 at the end of the course.
