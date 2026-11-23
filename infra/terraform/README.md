# ScholarChain infrastructure: bounded EMR run of the Spark graph stage (Phase 6)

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
| Terraform CLI | `= 1.17.0` | `required_version` in `base/versions.tf` and `emr-run/versions.tf` |
| AWS provider | `= 6.73.0` | `required_providers` in both `versions.tf`; hashes in each `.terraform.lock.hcl` |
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
