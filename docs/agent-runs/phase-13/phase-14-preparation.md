# Phase 14 preparation: shortest viable deployment sequence (orchestrator, read-only)

Prepared 2026-11-28 after the Phase 13 gate (H13-23). **Nothing here is authorised.** Each `[A#]`
is a separate recorded human approval under `docs/agent-runs/phase-14/`. Cost figures are the
COSTS.md estimates (prices mostly [U]; the human checks them before each approval). Budget path:
the $10.06 minimum (H13-21); Phase 14 needs only part of it.

Goal order: actual deployment → one successful collaboration query → demonstration evidence →
safe cleanup.

## Facts to establish first (unknown today, [U])

- Spend to date (Billing / Cost Explorer, project start to today): sets the headroom ($25 − spend).
- Which roots are applied. Known: `base` (Phase 6). Phase 12 plans were accepted, not applied
  (H12-G1). Foundation, network, identity, data, workflow, neptune and runtime are assumed not
  applied until a read-only plan shows otherwise.
- Whether graph outputs already exist under `s3://<bucket>/output/graph` for a registered run.
  The critical path (ER v2 regeneration, Spark regeneration) says they must be regenerated.
- Location of the ECR repository and the API-key-hash secret in the roots (the plan shows them).

## Sequence

| Step | What | Who | Cost | Approval |
|---|---|---|---|---|
| 0 | Commit Phase 13; fresh clone; `scripts/check.sh` (or `--skip-sbt` plus the recorded §8.2 run) | Human | none | Git is human-only |
| 1 | Install Docker; `docker run --rm hello-world`; `scripts/package.sh` on the clean commit (jars, image `scholarchain-services:<sha>`, manifest) | Human | none | **[A1]** Docker install |
| 2 | Read spend to date; confirm current prices for Fargate, interface endpoints, Neptune db.t4g.medium, EMR (if used) | Human | none | — |
| 3 | Read-only AWS planning session: `sts get-caller-identity` (account must match base state); Neptune read-only lookups (engine versions, parameter-group families, H13-16); `scripts/plan.sh` for foundation, network, identity, data, neptune, runtime (workflow only if needed by the plan graph); code-reviewer reviews the redacted plan records; human signs each PLAN-SHA256 | infra-engineer (read-only, `plan.sh`), code-reviewer, human | Pricing/CE calls only if approved | **[A2]** planning session; **[A3]** sign plans |
| 4 | Apply the no-hourly-charge roots in PLANNING.md order: foundation, identity, data (and the ECR repository and secret as the plans place them); set the API-key-hash secret value | Human | W0 standing ≈ $0.90/month | **[A4]** apply set 1 |
| 5 | Graph data for the demo. **Option L (cheapest):** regenerate ER v2 and Spark outputs locally on the repository sample, upload to `output/graph` and register the run (S3 and DynamoDB requests only). **Option E:** W2 Spark on EMR (bound $1.48; needs Hadoop curated outputs in S3, otherwise W1 too, bound $1.88) | hadoop / entity-resolution / spark engineers (local), storage-engineer (register), human (upload, EMR apply) | L: cents; E: $1.48-$3.36 | **[A5]** choose L or E and approve |
| 6 | **Billable window W4, one Neptune lifetime, with a fixed `stop_by_utc`:** network `interface_endpoints_enabled = true`; neptune `neptune_enabled = true`; identity re-plan with `neptune_cluster_resource_id`; Neptune load (loader task, HD-10 option D) and set the run ACTIVE | Human applies; storage-engineer loader under approval | W4 bound $2.86 (≈ $0.61/h while up) | **[A6]** W4 window, cost bound, stop time |
| 7 | Plan and apply `runtime` with `image_tag = <sha>`, `services_backend_ready = true`, desired counts 0; record PLAN-SHA256 and Git SHA in the deploy approval file (README §15.5 step 3) | Human | in W4 | **[A7]** runtime plan/apply and deploy approval file |
| 8 | `/deploy` → deploy-engineer runs `scripts/deploy.sh --environment course --git-sha <sha> --desired-counts <one per role> --approval-ref <file> --runtime-plan-sha256 <sha256> --record-file releases/<…>` (read-only gate, build or find image, push, digest, scale, verify) | deploy-engineer | in W4 (ECR push) | covered by [A7]; ECR push is behind it (H13-5) |
| 9 | `scripts/smoke-test.sh --target aws` (health, readiness, bounded query, idempotency, evidence, 401); then **one collaboration query** (`POST /v1/query`, poll `GET /v1/jobs/{id}`, fetch `/v1/evidence/{id}`; optionally `/v1/graph/nodes/{id}/neighbors`, `/v1/explain`) with offline synthesis | deploy-engineer (smoke), experiment-engineer or human (query) | in W4 | **[A8]** demo query (no Bedrock: rag mode offline) |
| 10 | Evidence: `scripts/archive-evidence.sh` (plan checksums, redacted records, package manifest, deployment record, smoke output, query and evidence responses) into `docs/agent-runs/phase-14/`; no S3 upload | deploy-engineer / orchestrator | none | — |
| 11 | **Teardown inside W4, before `stop_by_utc`:** runtime desired counts 0 (reviewed runtime plan and apply), `neptune_enabled = false`, `interface_endpoints_enabled = false`; on failure at step 9, `scripts/rollback.sh` first (recorded approval) | Human | ends hourly charges | **[A9]** teardown plans and applies |
| 12 | Safe cleanup: `scripts/cleanup.sh` (human only; preserves state, logs, final reports; read-only ACTIVE-revision inventory, O13-4); decide retained task revisions (human deregister step), ECR images, secret and data stores (keep for Phase 15-16 or remove); confirm with a read-only plan and Billing the next day | Human | stops W0 if removed | **[A10]** cleanup scope |

Estimated Phase 14 spend: W4 $2.86 + W0 $0.90 (+ Option E $1.48-$3.36) ≈ **$3.76-$7.12**, inside the
$10.06 path, which keeps W3 (embedding ingest) and W7 (evaluation) for Phase 16. Semantic retrieval
is off in the deployed configuration, so no embedding ingest is needed for the Phase 14 query.

## Immediate prerequisites (local, no AWS, no cost) — added after commit `ace0710`

### P1. Docker on an Intel Mac ([A1], human)

- Either **Docker Desktop for Mac with Intel chip** (`brew install --cask docker`, then open
  Docker.app once and accept the licence; free for personal and education use; BuildKit is the
  default builder), or **Colima** (`brew install colima docker docker-buildx`, `colima start --cpu 4
  --memory 8 --disk 40`; then add `"cliPluginsExtraDirs": ["/usr/local/lib/docker/cli-plugins"]` to
  `~/.docker/config.json` so `docker buildx` is found). macOS version, RAM and disk requirements of
  the current Docker Desktop release are [U]: check the release notes before installing.
- The Dockerfile uses `COPY --chmod`, which needs BuildKit (B13-2). An Intel Mac builds linux/amd64
  natively, which matches the runtime default `cpu_architecture = X86_64` (R-P13 m4 does not bite
  on this host).
- Verify: `docker version`, `docker info`, `docker buildx version`, `docker run --rm hello-world`.

### P2. Tool prerequisites (scripts/check.sh and package.sh headers)

bash 4+ first on PATH (macOS `/bin/bash` 3.2 is refused), git, python3 3.11+ first on PATH with
PyYAML at the ledger pin (system `/usr/bin/python3` is 3.9.6), jq, JDK 17+, sbt, unzip, shasum,
Terraform exactly 1.17.0, network access to the Terraform Registry for `init -backend=false`;
shellcheck optional.

### P3. Fresh-checkout validation (H13-9, human)

Run in a fresh clone, because `package.sh` refuses a dirty tree and the working checkout keeps the
untracked backlog file. Package the SHA that will be deployed (after the closure-documentation
commit, that commit's SHA).

### P4. Local packaging

`scripts/package.sh` in the fresh clone writes `target/package-evidence/<sha>-<UTC>/`
(`package-manifest.txt`, `SHA256SUMS`); image `scholarchain-services:<sha>`. It never pushes. Copy
the manifest and SHA256SUMS into `docs/agent-runs/phase-14/` later (archive-evidence.sh).

## Known risks on this path

- First real runs of package.sh (BuildKit `COPY --chmod`, image architecture vs X86_64, m4) and of
  deploy.sh; Fargate dockerLabels and container credentials unverified [U].
- Every runtime role needs the Neptune endpoint (H13-20), so no runtime task can start outside W4.
- A forgotten W4 costs about $14.6/day; teardown is inside the window's bound.
- Neptune load and ACTIVE registration in AWS have not run since the Phase 12 roots were written.
- The `/deploy` arguments must include `--runtime-plan-sha256` (passed through `$ARGUMENTS`; no
  constitutional change needed).
