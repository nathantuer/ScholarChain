# Phase 13 handback (orchestrator)

> **Status after the human gate (2026-11-28, H13-17..H13-23, human-gate.md):** provisionally
> accepted within the locally validated scope. The human ran individual GNU Bash syntax checks:
> SYNTAX-OK for deploy.sh, rollback.sh and cleanup.sh. Section 4 decisions answered: limitations
> accepted, Neptune architecture retained, $10.06 minimum path prioritised, guard unchanged. The
> reviewer verdict remains REQUEST-CHANGES (no critical or major). Phase 14 sequence:
> phase-14-preparation.md.

Phase 13, README.md:1873-1954. Start commit `0ce68df`. Prepared 2026-11-28 after the §8.2 check.
**The full professor acceptance gate is not claimed as satisfied:** cloud smoke tests, new reviewed
plans for the changed roots, Docker image build and the human clean-checkout validation remain.

## 1. Verification status

| Gate | Result | Kind |
|---|---|---|
| §8.2 `sbt -batch check` | **exit 0**, 2283 s, inputs-sha256 `d00504ac77c3db806eac3bb34ee696f3188aed9755e8bbf7f272de5d60416ea2` (795 files); modules 669 / 693 / 430 / 152 / 598 / 257 / 152 / tests 1549, all Failed 0; Python 387 | Local tests, executed (verification/full-check.md) |
| Independent tests T13-1 | 1549 total in `tests/`; both its findings since fixed (symlink defect, executable bits) | Local tests |
| Code review R-P13 | REQUEST-CHANGES, no critical or major (reviews/R-P13.md) | Static review |
| Code re-review R-P13-2 | **REQUEST-CHANGES, no critical or major remains**; all fixes verified; two minor test gaps (§4) | Static review |
| `terraform fmt -check -recursive` | exit 0 (T13-1); `init -backend=false` + `validate` exit 0 in runtime, identity, data, workflow, neptune (I13-1, before I13-2's ecs.tf label change; fmt re-run after it) | Static, local |
| `bash -n`, `--help`, `--dry-run` | seven allowed scripts pass (agents) | Static and dry run |
| `bash -n` deploy.sh, rollback.sh, cleanup.sh | **not run by anyone** (guard blocks agents) | Human action |
| shellcheck, tfsec, checkov | not installed; not run | Open |
| Docker build, ECR, ECS, Terraform plan/apply, AWS, Bedrock | **not run** (H13-2) | Open |

Execution vs static vs dry run: only local sbt/Python tests, terraform fmt/validate and script dry
runs with stubbed `aws`, `curl`, `sbt`, `terraform`, `docker` were executed. No AWS call, no plan, no
image build, no deployment happened in Phase 13.

## 2. Requirements: completed

- Nine interfaces: `scripts/check.sh`, `package.sh`, `plan.sh`, `deploy.sh`, `smoke-test.sh`,
  `run-bounded-pipeline.sh`, `run-experiment.sh` (+ `scripts/schemas/experiment-manifest.schema.json`,
  two examples, `scripts/lib/manifest_validate.py`), `archive-evidence.sh`, `cleanup.sh`; README §15
  (§15.1-15.5) documents commands, variables, approvals, evidence and rollback.
- SWO-1 AWS backend (`Backing.aws`, container credentials, role scoping, deployed
  `application.aws.conf`), SWO-2 readiness/replay (`readyNow`, fixed replay text), SWO-3 SQS
  (`SqsWorkQueue`, `SqsBatchProducer`, `RagCorpusMain ingest --queue sqs`, data embedding-ingest
  role) — H13-13..H13-15.
- SWO-9/10/11: Neptune family derived, timeout in the instance group only, groups gated (H13-16);
  `skip_destroy = true` (H13-8); redaction keeps 64-hex (H13-7); COSTS.md (H13-11).
- H13-5: SHA tag interface (`SCHOLARCHAIN_IMAGE_TAG`, 40-hex only), config baked into the image,
  package manifest with per-jar SHA-256, no push outside deploy.sh. H13-6: manifest schema,
  checksum-bound approval, allow-listed operations, `--execute` gate. H13-3: redacted, versioned
  archive; S3 destination validated and printed only.
- Deploy gate: read-only task-revision gate (backend-ready and git-sha docker labels) before build
  and push; `--runtime-plan-sha256` required and bound in the approval file.
- Pre-existing build breaks fixed (services assembly native-image metadata; ER okio kotlin_module).
- Backlog triaged (agent-reports/S13-4.md); historical evidence untouched.

## 3. Requirements: remaining (not done in Phase 13)

- README "run every non-destructive script in the bounded environment": no AWS authorised.
- Docker image build (Docker was absent at start, O13-1); `package.sh` real run.
- Six dependency-limited plan requirements preserved; **H12-G1 signed plans of identity and data are
  stale** (code changed) and runtime, workflow, neptune need first plans; read-only Neptune
  parameter lookups (H13-16) at the first neptune plan.
- Critical path for Phases 14-15 unchanged: ER v2 regeneration, Spark regeneration, corpus rebuild,
  live ITs, Hadoop EMR evidence (the ER jar has no Main-Class; the class is named explicitly).
- Guard proposals from S13-2 (AG-06 now; c+e optional; a, b, d, f deferred; three new findings)
  await factory-engineer and human ratification (non-blocking, H13-12).

## 4. Decisions for the human

1. **Accept R-P13-2 as is, or authorise one short cycle.** Open minor: mA (no test pins the new
   deploy.sh gate order), mB (symlinked `raw/` refusal untested); nits nC (README :2268-2272 stale
   sequence), nD (21 s is a 1 s margin over the SQS long poll). Fixing mA/mB means one test-engineer
   cycle plus one more full `sbt check` (~40 min). Recommendation: accept as deferred to the start of
   Phase 14 (they are tests of correct code, not defects).
2. **Deferred minors** m3 (SQS enqueue before ingest refusals), m4 (no `--platform` in docker build;
   deploy.sh catches it), m5 (heartbeat failures not acted on), m7 (test gaps), n3 (config comment),
   n4 (provider not closed): reviewer judges none blocks approval.
3. **m6 / Neptune coupling:** every runtime role requires the Neptune endpoint, so any runtime window
   pays for Neptune. Option: require it only for query-api, query-worker and graph-api
   (storage-engineer + service-engineer + infra-engineer change).
4. **Budget:** COSTS.md estimates: minimum path $10.06; full plan without live Bedrock $23.10; **with
   live Bedrock $25.50, above the $25 total** before spend to date (unknown). Prices mostly [U];
   20 % contingency. Choose the path for Phases 14-16; each billable window still needs approval.
5. **Guard disclosures:** St13-1 and R13-1 made edits with the Edit tool after a Bash write was
   blocked (own files); I13-2 and T13-1 each named or globbed a guarded script in a read-only grep
   (blocked, nothing ran). Accept, or ask factory-engineer to act on S13-2 gap e.
6. Fargate `dockerLabels`, `skip_destroy` semantics, SQS batch authorisation, instance-level
   `neptune_query_timeout`: [U] until plan and AWS documentation checks.

## 5. Human commands

```bash
# Syntax of the guarded scripts (never machine-checked)
bash -n scripts/deploy.sh scripts/rollback.sh scripts/cleanup.sh; echo "exit=$?"

# Docker prerequisite (H13-5)
brew install --cask docker        # or: brew install docker colima && colima start
docker version && docker run --rm hello-world

# Optional linters
brew install shellcheck && shellcheck -x scripts/*.sh scripts/lib/*.sh

# Fresh-clone validation (H13-9), after the commit
git clone <private-repo-url> /tmp/sc-fresh && cd /tmp/sc-fresh
git rev-parse HEAD
scripts/check.sh                 # all gates; or --skip-sbt for the fast gates
scripts/package.sh               # needs Docker; writes target/package-evidence/<sha>-<UTC>/
```

Commit (human only; suggested message, no trailers):

```bash
git add -A -- build.sbt project/DockerLocal.scala docker/services/Dockerfile infra/terraform modules scripts tests docs/agent-runs/phase-13
git status --short    # confirm docs/autograder-repair-backlog.md stays untracked; no state, tfvars or .terraform paths
git commit -m "Phase 13: build, deployment and experiment automation; AWS backend, readiness replay and SQS ingest"
git push
```

## 6. Deployment dependencies and blockers (Phase 14)

1. Commit and fresh-clone validation (§5).
2. Docker installed; `package.sh` produces the image `scholarchain-services:<sha>` and job jars.
3. New reviewed plans (`scripts/plan.sh`) for identity, data, workflow, neptune and runtime, with
   human signature; Neptune lookups first (H13-16). ECR repository and Secrets Manager API-key
   hashes in place.
4. Human-run runtime apply with `image_tag = <sha>`, `services_backend_ready = true` and desired
   counts 0 (README §15.5); then `/deploy` (deploy-engineer) with `--runtime-plan-sha256` and an
   approval file naming the plan SHA and Git SHA.
5. `smoke-test.sh --target aws` (health, readiness, bounded query, idempotency, evidence, 401).
6. Budget path chosen (§4.4); each billable window approved.

## 7. Changed files (uncommitted, against `0ce68df`)

Modified: `build.sbt`; `docker/services/Dockerfile`; `project/DockerLocal.scala`;
`infra/terraform/{PLANNING.md,README.md}`, `environments/course.tfvars.example`,
`data/{iam,main}.tf`, `identity/{main,outputs,runtime-roles,variables}.tf`,
`neptune/{main,neptune,outputs,variables}.tf`, `runtime/{ecs,main,outputs,variables}.tf`,
`workflow/{outputs,sqs,variables}.tf`; `modules/rag/` (RAG.md, rag-ingest.example.conf,
runtime.example.conf, cli/LiveWiring.scala, cli/RagCorpusMain.scala, embed/Providers.scala,
runtime/RuntimeSettings.scala, runtime/Synthesis.scala, test cli/LiveWiringSuite.scala);
`modules/services/` (SERVICES.md, openapi/scholarchain-v1.yaml, application.example.conf,
app/OpsApi.scala, app/QueryApi.scala, compose/ServiceApp.scala, compose/ServiceConfig.scala,
http/ApiError.scala, Main.scala, resilience/Resilience.scala; tests CompositionSuite,
IdempotencySuite, OpenApiContractSuite, ResilienceSuite, TestSupport); `modules/storage/`
(STORAGE.md, storage.example.conf, aws/AwsClients.scala, aws/NeptuneDataAdapters.scala,
cli/EmbeddingCommands.scala, config/StorageSettings.scala, embedding/EmbeddingIngestRunner.scala,
embedding/WorkQueue.scala, load/NeptuneLoader.scala, repo/ArtifactRegistry.scala; test
config/StorageSettingsSuite.scala); `scripts/{cleanup,deploy,plan,rollback,run-bounded-pipeline,smoke-test}.sh`,
`scripts/lib/common.sh`; `tests/.../infra/{BoundedPipelineScriptSuite,GuardedScriptsStaticSuite,IdentityGrantsSuite,InfraSupport,PlanScriptSuite,SmokeTestScriptSuite}.scala`.

New: `infra/terraform/COSTS.md`; `modules/rag/.../runtime/LiveRuntime.scala`, tests
`cli/SqsIngestSuite.scala`, `cli/StubSqsClient.scala`, `runtime/LiveRuntimeSuite.scala`;
`modules/services/.../application.aws.conf`, `compose/AwsBacking.scala`, test `AwsBackingSuite.scala`;
`modules/storage/.../aws/AwsRuntimeStores.scala`, `aws/SqsWorkQueue.scala`,
`embedding/BatchMessage.scala`, `runtime/LiveGraphRun.scala`, tests `aws/AwsRuntimeStoresSuite.scala`,
`aws/SqsWorkQueueSuite.scala`, `runtime/LiveGraphRunSuite.scala`; `scripts/{archive-evidence,check,package,run-experiment}.sh`,
`scripts/lib/manifest_validate.py`, `scripts/schemas/**`; `tests/.../infra/{P13ScriptsSuite,P13Support,P13TerraformSuite}.scala`,
`tests/.../services/P13AwsCompositionSuite.scala`; `docs/agent-runs/phase-13/**`.
Untracked and to stay untracked: `docs/autograder-repair-backlog.md`.

## 8. Open security and compatibility checks

- Guarded-script syntax (§5); shellcheck, tfsec, checkov not run.
- Container credentials, Fargate docker labels, BuildKit `COPY --chmod` unverified on AWS/Docker.
- archive-evidence: hard links to forbidden files not detected (pre-existing); the `--test-reports`
  glob does not resolve a symlinked `target/`.
- sc_redact misses an account ID directly adjacent to a-f characters; Phase 6 `emr-*.sh` redaction
  not reviewed.
- Approval files are writable by the orchestrator (residual risk, README §15.2).
- Not reviewed by code-reviewer within budget: SERVICES.md, STORAGE.md, OpenAPI diff, emr-*.sh,
  COSTS.md figures, P13TerraformSuite/TerraformSourceSuite in depth.
- Process: four §8.3 budget overruns (S13-2, B13-2, T13-1 slightly; B13-2's unrequested full check);
  repeated Stop-hook refusals were hook timeouts (full check 38 min vs 840 s budget), not failures.

Phase 14 does not start without human approval.
