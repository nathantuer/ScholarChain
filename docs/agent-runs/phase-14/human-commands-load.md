# Option F: loader and Titan-ingest commands for the human (H14-37). Prepared 2026-11-29, about 21:30 CST

**Status: UNVERIFIED LIVE.** These commands were assembled by the orchestrator from source reading:
- `StorageLoadMain.scala:64-96`, `RagCorpusMain.scala:33-63`;
- `StorageSettingsLoader` (required keys and patterns), `ConfigLoader.envVarFor`
  (`SCHOLARCHAIN_` + key, with `.` and `-` replaced by `_`);
- `storage.example.conf`, `rag-ingest.example.conf`, `STORAGE.md` §3.1 and §16;
- `data/outputs.tf`, `neptune/outputs.tf`.

Nothing here has run before. Stop at the first non-zero exit and paste the message.

## Approvals and bounds

- **Load gate approved** under H14-37(2): least-privilege temporary credentials in a named local
  profile, removed after use, never shown.
- **G-F3 approved** under H14-37(3): Titan ingest, ≤ $0.50, with verified inputs, bounded counts and
  a cost check.

## Conventions

- **Launch, CORRECTED at about 22:15 CST (H14-43).** The `scala-library` exclusion at
  `build.sbt:284-287` applies to the Spark job jars only.
  - The orchestrator checked the **services** assembly
    `~/sc-b-a51883b/modules/services/target/scala-3.3.9/scholarchain-services-0.1.0-SNAPSHOT.jar`. It
    contains `scala/collection/immutable/List.class` and both `StorageLoadMain` and `RagCorpusMain`.
  - So the CLIs can run directly with `java -cp "$JAR" <main> …`. That is faster than sbt, and safe
    to run in parallel; **two sbt instances in one clone would collide.**
  - The `sbt runMain` forms below still work. Prefer the java forms from the 22:15 reply (`run_s` and
    `run_r` redefined).
- **Credentials:** they go into a separate private credentials file, `~/ScholarChain-private/p14-creds`
  (mode 0600). The file is passed **per command** with `AWS_SHARED_CREDENTIALS_FILE=…`, so your normal
  CLI credentials are untouched. Removal is `rm` of that one file.
- **Two roles:**
  - `loader` (S3 graph read, DynamoDB writes; the Neptune grant comes from the `neptune` root): for
    `verify`, `load-*` and `activate`;
  - `embedding-ingest` (Titan, S3 Vectors, semantic-context): for `build-corpus` and `ingest`.
  - Sessions last at most 1 h. Assume the role again when one expires.
- **Graph run:** `run1:5a1e3c00-0000-4000-8000-00000000e301`.

## L0. Find the load manifests (read-only, your normal credentials)

```sh
cd ~/ScholarChain && export AWS_REGION=us-east-2 AWS_PAGER=""
GR=$(terraform -chdir=infra/terraform/data output -raw graph_root); echo "$GR"     # expect s3a://<base bucket>/output/graph
B=$(printf %s "$GR" | sed -E 's#^s3a://([^/]+)/.*#\1#')
aws s3 ls "s3://$B/output/graph/graph/load-manifests/" --recursive | awk '{print $3, $4}' | grep -E 'load-manifest\.json$'
```

- **Corrected at about 21:45 CST (H14-39).** The Spark output has a fixed `graph/` component under the
  graph root, so the keys are `output/graph/graph/load-manifests/…`.
- **Evidence:** the local e301 copy at `~/ScholarChain-private/p6-emr-e301/graph-root/graph/load-manifests/`,
  and the e301 Neptune manifest, whose file paths start with
  `s3a://<bucket>/output/graph/graph/exports/…`.
- `--graph-root` and the `graph_root` output stay at `…/output/graph`, the parent, as in the local dry
  run.
- **Expect four:** `type=dynamodb`, `type=neptune`, `type=s3` (entity links) and `type=s3-vectors` (not
  used: vectors come from the Titan ingest). Each is under
  `window=all/run=run-5a1e3c00-0000-4000-8000-00000000e301/`.

## L1. Private configuration (no secrets; it holds names and one role ARN, so keep it private)

```sh
cd ~/ScholarChain
O=$(terraform -chdir=infra/terraform/data output -json)
CONF=~/ScholarChain-private/phase14-load.conf
[ -e "$CONF" ] && echo "EXISTS: $CONF" || ( umask 077; cat > "$CONF" <<EOF
# Phase 14 option F loader and ingest configuration (H14-37). Private.
scholarchain {
  store {
    root = "$(jq -r .store_root.value <<<"$O")"
    graph-root = "$(jq -r .graph_root.value <<<"$O")"
    region = "us-east-2"
    bucket-region = "us-east-2"
    profile = "sc-p14-loader"
    credentials = "profile"
    dynamodb { table-prefix = "$(jq -r .table_prefix.value <<<"$O")" }
    vectors { bucket = "$(jq -r .vector_bucket_name.value <<<"$O")", index-mode = "CLASSIC" }
    neptune {
      # Placeholders until the neptune apply. load-neptune and activate get the real values through
      # SCHOLARCHAIN_STORE_NEPTUNE_ENDPOINT and SCHOLARCHAIN_STORE_NEPTUNE_LOADER_ROLE_ARN (step L6).
      endpoint = "pending.cluster-pending.us-east-2.neptune.amazonaws.com"
      port = 8182
      loader-role-arn = "$(jq -r .loader_role_arn.value <<<"$O")"
    }
  }
  rag {
    ingest {
      region = "us-east-2"
      store-root = "$(jq -r .store_root.value <<<"$O")"
      vectors { bucket = "$(jq -r .vector_bucket_name.value <<<"$O")" }
      dynamodb {
        registry-table = "$(jq -r '.table_names.value["artifact-registry"]' <<<"$O")"
        ledger-table = "$(jq -r '.table_names.value["run-ledger"]' <<<"$O")"
      }
      indexes = ["researcher-profile-v1", "collaboration-community-v1", "collaboration-path-v1", "paper-abstract-v1", "topic-institution-summary-v1"]
      provider = "bedrock"
      descriptor-version = "emb1;bedrock;amazon.titan-embed-text-v2:0;d1024;l2;cosine;in=identity"
      bounds { max-units-per-run = 10000, embed-batch-size = 16, units-per-part = 5000 }
      api-call-timeout-seconds = 60
    }
  }
}
EOF
); unset O
sed -E 's/[0-9]{12}/<acct>/g' "$CONF"; grep -c null "$CONF"      # expect 0 nulls
```

- The `neptune.loader-role-arn` key needs any valid role ARN at load time. Before `load-neptune` it is
  replaced by `bulk_loader_role_arn` (step L6).
- If `RagCorpusMain` refuses the `rag.ingest` block, for example over missing `prices`, paste the
  message. The example's `prices` list is placeholder ASSUMPTION data; I'll give the exact missing
  keys.

## L2. Temporary credentials (after the data apply: done; load gate: approved)

```sh
cd ~/ScholarChain && export AWS_REGION=us-east-2 AWS_PAGER=""
CR=~/ScholarChain-private/p14-creds; ( umask 077; touch "$CR" )
p14_assume() {  # <profile> <terraform output name>
  local arn; arn=$(terraform -chdir=infra/terraform/data output -raw "$2")
  set -- "$1" $(aws sts assume-role --role-arn "$arn" --role-session-name "sc-p14-$1" --duration-seconds 3600 \
      --query 'Credentials.[AccessKeyId,SecretAccessKey,SessionToken]' --output text)
  AWS_SHARED_CREDENTIALS_FILE="$CR" aws configure set aws_access_key_id "$2" --profile "$1"
  AWS_SHARED_CREDENTIALS_FILE="$CR" aws configure set aws_secret_access_key "$3" --profile "$1"
  AWS_SHARED_CREDENTIALS_FILE="$CR" aws configure set aws_session_token "$4" --profile "$1"
  AWS_SHARED_CREDENTIALS_FILE="$CR" AWS_CONFIG_FILE=/dev/null aws sts get-caller-identity --profile "$1" --query Arn --output text | sed -E 's/[0-9]{12}/<acct>/'
}
p14_assume sc-p14-loader loader_role_arn          # expect assumed-role/<prefix>-...loader.../sc-p14-sc-p14-loader
p14_assume sc-p14-ingest embedding_ingest_role_arn
ls -l "$CR"                                       # expect -rw-------
```

Credentials are never printed. Run `p14_assume …` again when a session expires (1 h).

## L3. DynamoDB data plane (loader profile), in the clone

```sh
cd ~/sc-b-a51883b && git rev-parse HEAD && export AWS_REGION=us-east-2 AWS_PAGER=""    # expect a51883b2…; keep this shell open for L4
G=run1:5a1e3c00-0000-4000-8000-00000000e301; CONF=~/ScholarChain-private/phase14-load.conf; CR=~/ScholarChain-private/p14-creds
GR=$(cd ~/ScholarChain && terraform -chdir=infra/terraform/data output -raw graph_root); B=$(printf %s "$GR" | sed -E 's#^s3a://([^/]+)/.*#\1#')
K=$(aws s3 ls "s3://$B/output/graph/graph/load-manifests/" --recursive | awk '{print $4}' | grep -E 'load-manifest\.json$')
pick() { local n; n=$(printf '%s\n' "$K" | grep -c "type=$1/"); [ "$n" = 1 ] || { echo "STOP: $n manifests for type=$1"; return 1; }; printf 's3://%s/%s' "$B" "$(printf '%s\n' "$K" | grep "type=$1/")"; }
MD=$(pick dynamodb) && MS=$(pick s3) && MN=$(pick neptune) && printf '%s\n%s\n%s\n' "$MD" "$MS" "$MN"
run_s() { AWS_SHARED_CREDENTIALS_FILE="$CR" AWS_REGION=us-east-2 sbt -batch "storage/runMain scholarchain.storage.cli.StorageLoadMain $*"; }
run_s verify --config "$CONF" --profile sc-p14-loader --manifest "$MD"
run_s verify --config "$CONF" --profile sc-p14-loader --manifest "$MN"
run_s load-dynamodb --config "$CONF" --profile sc-p14-loader --manifest "$MD" --confirm-run "$G"
run_s load-entity-links --config "$CONF" --profile sc-p14-loader --manifest "$MS" --confirm-run "$G"
run_s status --config "$CONF" --profile sc-p14-loader --store dynamodb --graph-run "$G"
```

- The manifests are picked automatically from L0. The step stops unless exactly one manifest exists
  for each type.
- **Stop:** a non-zero exit (1 = failed, with the report path; 2 = refused). Paste the report summary.
- `verify` of the S3 entity-link manifest is not listed in the CLI usage. If you want it, try it once
  and report the result.

## L4. Titan ingest, G-F3 (ingest profile, ≤ $0.50)

```sh
cd ~/sc-b-a51883b
C=run1:$(uuidgen | tr A-Z a-z); I=run1:$(uuidgen | tr A-Z a-z); A=run1:$(uuidgen | tr A-Z a-z)
printf 'corpus=%s\ningest=%s\nattempt=%s\n' "$C" "$I" "$A" | tee ~/ScholarChain-private/p14-ingest-ids.txt
SR=$(cd ~/ScholarChain && terraform -chdir=infra/terraform/data output -raw store_root)
GRT=$(cd ~/ScholarChain && terraform -chdir=infra/terraform/data output -raw graph_root)
run_r() { AWS_SHARED_CREDENTIALS_FILE="$CR" AWS_REGION=us-east-2 sbt -batch "rag/runMain scholarchain.rag.cli.RagCorpusMain $*"; }
run_r build-corpus --config "$CONF" --graph-root "$GRT" --graph-run "$G" --run-id "$C" --ingest-run "$I" \
  --store-root "$SR" --profile sc-p14-ingest --confirm-run "$G" 2>&1 | tee ~/ScholarChain-private/p14-build-corpus.log | tail -40
```

**G-F3 cost check before `ingest`:** paste the build-corpus count report (units, by index, and the
token estimate if printed).
- Proceed only if units ≤ 10,000 (`max-units-per-run`) and the estimated input tokens ≤ 20 M.
  Titan Text Embeddings V2 costs about $0.02 per M input tokens, so that is ≤ $0.40; the price is
  [U] until the console is checked.
- Otherwise stop.

```sh
M="$SR/semantic-context/type=embedding-manifest/graph-run=run-${G#run1:}/ingest=run-${I#run1:}/manifest.json"
AWS_SHARED_CREDENTIALS_FILE="$CR" AWS_REGION=us-east-2 sbt -batch "storage/runMain scholarchain.storage.cli.StorageLoadMain verify-embedding-manifest --config $CONF --profile sc-p14-ingest --manifest $M"
run_r ingest --config "$CONF" --manifest "$M" --attempt-run "$A" --provider bedrock --profile sc-p14-ingest --confirm-run "$G" --queue manifest 2>&1 | tee ~/ScholarChain-private/p14-ingest.log | tail -60
run_r ingest --config "$CONF" --manifest "$M" --attempt-run "$A" --verify --provider bedrock --profile sc-p14-ingest --confirm-run "$G" --queue manifest 2>&1 | tail -40
```

- If build-corpus prints a different manifest URI, use the printed one.
- `ingest` reports live S3 Vectors smoke queries (subject IDs and ranks). **Paste them: this is
  live-semantic evidence.**
- It also writes the index binding that the runtime startup check needs (SEMANTIC_NOT_READY
  otherwise).

## L5. Neptune via the SSM loader host (README `infra/terraform/README.md` §14.5 option D; written about 22:00 CST)

### L5a. Loader-host plan (plain Terraform; `plan.sh` does not list this root)

The plan is a G-F4 item. The orchestrator reviews it before you apply.

```sh
cd ~/ScholarChain && export AWS_REGION=us-east-2 AWS_PAGER=""
P=~/ScholarChain-private/plans/phase-14
aws ssm get-document --name SSM-SessionManagerRunShell --query Content --output text 2>/dev/null | grep -Ei 'kms|s3BucketName|cloudWatchLogGroupName|Encryption' || echo "no session preferences document (defaults)"
session-manager-plugin --version
NE=$(terraform -chdir=infra/terraform/neptune output -raw cluster_endpoint); echo "$NE"
terraform -chdir=infra/terraform/loader-host init -input=false | tail -2
terraform -chdir=infra/terraform/loader-host plan -input=false -var 'stop_by_utc=2026-11-30T07:30:00Z' \
  -var "neptune_cluster_endpoint=$NE" -out "$P/loader-host.tfplan" 2>&1 | tee "$P/plan-loader-host.log" \
  | sed -E 's/[0-9]{12}/<acct>/g' | grep -E '^  # |Plan:|Error|precondition'
shasum -a 256 "$P/loader-host.tfplan"
```

- **Expect:** about 4 to add (the instance, its role, the instance profile and the
  AmazonSSMManagedInstanceCore attachment), 0 change, 0 destroy. `stop_by_utc` must be ≤ 6 h after the
  plan time; 07:30Z is accepted until 01:30Z.
- If the session-preferences check finds KMS, S3 or CloudWatch settings, **stop** (README §14.5,
  prerequisite 3).
- Paste the `# …` lines, the `Plan:` line and the SHA-256.

### L5b. Apply (after review), then wait for SSM Online

```sh
[ "$(shasum -a 256 "$P/loader-host.tfplan" | awk '{print $1}')" = <SHA from L5a> ] && echo checksum-ok || echo STOP
terraform -chdir=infra/terraform/loader-host apply -input=false "$P/loader-host.tfplan" 2>&1 | tee "$P/apply-loader-host.log" | grep -E 'Apply complete|Error'
date -u '+loader host up %H:%M:%SZ (self-terminates about 120 min after boot)'
ID=$(terraform -chdir=infra/terraform/loader-host output -raw instance_id)
for i in $(seq 1 30); do s=$(aws ssm describe-instance-information --filters "Key=InstanceIds,Values=$ID" --query 'InstanceInformationList[0].PingStatus' --output text); echo "$i $s"; [ "$s" = Online ] && break; sleep 10; done
```

### L5c. Tunnel (terminal 3; keep it open) and the `/etc/hosts` line

```sh
cd ~/ScholarChain && export AWS_REGION=us-east-2
eval "$(terraform -chdir=infra/terraform/loader-host output -raw port_forward_command)"
```

Expect `Port 8182 opened for sessionId …` and `Waiting for connections...`. In another terminal:

```sh
NE=$(cd ~/ScholarChain && terraform -chdir=infra/terraform/neptune output -raw cluster_endpoint)
grep -q "$NE" /etc/hosts || echo "127.0.0.1   $NE   # sc-p14-tunnel" | sudo tee -a /etc/hosts
dscacheutil -q host -a name "$NE" | grep ip_address     # expect 127.0.0.1
```

### L5d. ListLoaderJobs probe (read-only; stop F-S4 on a TLS or 403 error)

```sh
p14_assume sc-p14-loader loader_role_arn     # if more than 50 min since L2 (sessions last 1 h)
AWS_SHARED_CREDENTIALS_FILE=~/ScholarChain-private/p14-creds AWS_CONFIG_FILE=/dev/null AWS_REGION=us-east-2 \
  aws neptunedata list-loader-jobs --endpoint-url "https://$NE:8182" --profile sc-p14-loader
```

- **Expect:** JSON such as `{"status": "200 OK", "payload": {"loadIds": []}}`. That proves DNS, TLS,
  SigV4 and the forward together. Do **not** add `--no-verify-ssl`; TLS verification stays on
  (H14-27).
- On a TLS, 403, timeout or `Could not connect` error: one diagnosis of ≤ 15 min, then stop F-S4.
  Paste the exact error.

### L5e. `load-neptune`, then `activate` (loader profile, in the L3 shell in the clone)

```sh
cd ~/sc-b-a51883b
export SCHOLARCHAIN_STORE_NEPTUNE_ENDPOINT="$NE"
export SCHOLARCHAIN_STORE_NEPTUNE_LOADER_ROLE_ARN=$(cd ~/ScholarChain && terraform -chdir=infra/terraform/neptune output -raw bulk_loader_role_arn)
NC=$(cd ~/ScholarChain && terraform -chdir=infra/terraform/neptune output -raw cluster_identifier)
run_s load-neptune --config "$CONF" --profile sc-p14-loader --manifest "$MN" --confirm-run "$G" --neptune-cluster-id "$NC" 2>&1 | tee ~/ScholarChain-private/p14-load-neptune.log | tail -40
run_s status --config "$CONF" --profile sc-p14-loader --store neptune --neptune-cluster-id "$NC" --graph-run "$G"
run_s activate --config "$CONF" --profile sc-p14-loader --graph-run "$G" --confirm-run "$G" --neptune-cluster-id "$NC" 2>&1 | tail -20
```

- `load-neptune` starts Neptune bulk-loader jobs: 80 files in 10 file sets (STORAGE.md §3.1). Neptune
  reads S3 through the gateway endpoint with the bulk-loader role, and the CLI polls the job through
  the tunnel (≤ 30 min, `load-poll-timeout-minutes`).
- `activate` needs the run to be LOADED and verified on **every** store the runtime reads together:
  DynamoDB, entity links, Neptune, and the semantic binding from L4. Run it only after L3, L4 and the
  load all report OK. If it refuses, paste the reason.
- `--neptune-cluster-id` is a registry label: storage has no Neptune control-plane client, so no RDS
  permission is needed.
- **The environment variables** `SCHOLARCHAIN_STORE_NEPTUNE_ENDPOINT` and
  `SCHOLARCHAIN_STORE_NEPTUNE_LOADER_ROLE_ARN` override the placeholders in the private config
  (`ConfigLoader.envVarFor`). The loader-role ARN here is the **bulk-loader** role that Neptune
  assumes, not the data loader role.

### L5f. Right after a successful load

Close the tunnel (Ctrl-C) and remove the hosts line: see L6. The loader-host destroy plan comes next,
before the runtime steps.

## L6. Removal (after the last load, and in any case at teardown)

```sh
rm -f ~/ScholarChain-private/p14-creds && ls ~/ScholarChain-private/p14-creds 2>&1 | grep -c 'No such'   # expect 1
sudo sed -i '' '/# sc-p14-tunnel$/d' /etc/hosts     # only if the L5 hosts line was added
```
