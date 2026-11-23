# ScholarChain infrastructure: bounded EMR run of the Spark graph stage (Phase 6)

Sections 1-8 cover the Phase 6 roots `base` and `emr-run`. Sections 9 and 10 cover the Phase 7
storage integration roots `storage-it` and `neptune-it` (work order I7): Terraform source only,
formatted and validated, **never planned, applied or deployed by an agent**.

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
| Terraform CLI | `= 1.17.0` | `required_version` in the `versions.tf` of `base`, `emr-run`, `storage-it` and `neptune-it` |
| AWS provider | `= 6.73.0` | `required_providers` in every `versions.tf`; hashes in each `.terraform.lock.hcl` (the two Phase 7 lock files are byte-identical copies of the `base` lock file) |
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
| `aws_s3vectors_index.production` | 0 or 5 | `researcher-profile-v1`, `collaboration-community-v1`, `paper-abstract-v1`, `collaboration-path-v1`, `topic-institution-summary-v1`; float32, metric `production_index_distance_metric` (default cosine), non-filterable keys of `IndexSchemas` (6 common keys, plus `venueEdgeId` for `paper-abstract-v1`). **Created only when `production_index_dimension` is set.** The dimension is immutable and fixed by the Phase 8 model, so the default `null` creates none. |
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
| loader | WriteVectors | `s3vectors:PutVectors`, `GetVectors` | test index, plus the five indexes when they exist (explicit index ARNs) |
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
`production_index_dimension` set it is 17 to add (5 more indexes). Review: Region us-east-2;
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
  -var 'trusted_principal_arns=["arn:aws:iam::<account>:role/<your role>"]'   # same value as the apply; expect 12 to destroy (17 with the five indexes), nothing from base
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
