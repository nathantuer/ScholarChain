# Phase 13 read-only preparation (orchestrator, 2026-11-28)

Prepared after the Phase 12 commit `4826cd2` (H12-G2). Read-only: no implementation, no agent
dispatch, no AWS, no Terraform, no tests, no Git. **Phase 13 has not begun.**

## A. The professor's requirements (verbatim source)

Source: `README.md:1873-1954` ("## Phase 13: create reproducible build, deployment, and experiment
automation"), at commit `4826cd2`. Purpose 1875-1877; Why 1879-1881; work order 1883-1946 (required
scripts 1888-1933, automation requirements 1935-1942, run and report 1944-1945); Gate 1948-1954.
The text is quoted in full in the orchestrator's chat hand-back of 2026-11-28; the README is the
authority.

## B. Orchestrator assessment and proposal (not the professor's text)

### B.1 Status of each requirement against the repository at `4826cd2`

| # | Requirement | Status | Evidence / gap |
|---|---|---|---|
| 1 | `scripts/check.sh` | **Missing** | Parts exist: `sbt check` (scalafmt, compile, tests, contract tests), `.claude/hooks/validate-agent-files.sh` (constitution, JSON, hook `bash -n`), Terraform fmt/validate done by hand in Phase 12. No single script; no shell-syntax pass of `scripts/`; no Terraform validate loop. |
| 2 | `scripts/package.sh` | **Missing** | `build.sbt` aliases `packageJobs` and `dockerLocal` and `docker/services` exist (build-engineer). Git-SHA image tags and checksum records not produced by a script. |
| 3 | `scripts/plan.sh` | **Partial** | Plan file, checksum, add/change/destroy counts, stateful flags, never applies (Phase 12). Gaps: commit SHA, a recorded target account and Region (today redacted on the console), an IAM-action summary. |
| 4 | `scripts/deploy.sh` | **Mostly implemented** | Dirty-tree refusal, recorded approval reference, Terraform-managed registration (HD-16), record step (Phase 12 reviews). To verify in Phase 13: recorded image digests and revisions; the README "apply" item is met by the human-run apply (D2) plus deploy.sh, which needs documenting. Not executed by any agent. |
| 5 | `scripts/smoke-test.sh` | **Partial** | Health/readiness, bounded query, evidence fetch, 401 error paths. Gap: no idempotency check. A real run needs a deployed system (SWO-1, Phase 14). |
| 6 | `scripts/run-bounded-pipeline.sh` | **Mostly implemented** | Approval file, cost bound, status, outputs and run manifests; to verify that dataset snapshot, run IDs and configuration are all recorded. |
| 7 | `scripts/run-experiment.sh` (manifest-driven) | **Missing** | `experiments/` and `load-tests/` are empty; no manifest format yet (experiment-engineer owns `experiments/**`). |
| 8 | `scripts/archive-evidence.sh` | **Missing** | Destination (repository directory vs approved S3 prefix) undecided. |
| 9 | `scripts/cleanup.sh` | **Implemented (Phase 12)** | Lists targets, plan-checksum confirmation, human-only. To verify the preserve policy (state, logs, final reports) against the cleanup policy. |
| — | Automation requirements (strict mode, no secrets, timeouts, safe retries, markers, exit codes) | **Implemented for existing scripts** via `scripts/lib/common.sh`; new scripts must reuse it. |
| — | Clean checkout | **Not verified** | Needs a fresh-clone run of `check.sh`. |
| — | Optional GitHub Actions | **None** | `.github/workflows/` absent; optional. |
| — | Run every non-destructive script in the bounded non-production environment; report command lines, env vars, approval points, evidence, rollback | **Not done** | Most cloud runs need deployed infrastructure (Phase 14) and budget. |

### B.2 Relevant outstanding work orders

SWO-1 (services `aws` backend; blocks deploy and smoke against AWS), SWO-2 (readiness latch, replay
text), SWO-3 (SQS integration), SWO-9 (m-C rollback vs deregistered revisions), SWO-10 (n-E, n-F,
n-G), SWO-11 (plan.sh hash redaction m1, foundation doc m2, README "$20" m3, Neptune family and
`neptune_query_timeout` m4, n1-n4), SWO-8 (guard self-test, factory-engineer, ratification), HD-12
(hadoop-engineer and build-engineer verify the jar entry point and arguments before execution),
SWO-4/5/6/7 (later phases).

### B.3 Dependencies to resolve before Phase 14

1. SWO-1 and SWO-2 (a deployable services image with the `aws` backend), and SWO-3 if SQS is used.
2. `package.sh` producing a Git-SHA-tagged image and recorded checksums; ECR push path settled.
3. Human applies of network, identity, data (signed plans; re-plan if stale), then real reviewed
   plans of runtime, neptune (after m4), workflow, observability, neptune-it as needed.
4. HD-1 ingress compatibility verification (smoke tests through the HTTP API need ingress enabled).
5. The API key hash value set by the human in Secrets Manager (no value in Terraform).
6. m-C decision (rollback path); smoke-test idempotency check.
7. Budget windows within the $25 total (interface endpoints, Neptune hours, EMR, model calls).

### B.4 Proposed assignments and order (one editing agent at a time, §8.3)

1. Human decisions (B.5).
2. experiment-engineer: experiment manifest schema and one example under `experiments/**` (no run).
3. build-engineer: Git-SHA image tag and artifact checksums in the packaging aliases if needed;
   with hadoop-engineer (read-only) the HD-12 jar entry-point verification.
4. infra-engineer: `check.sh`, `package.sh`, `run-experiment.sh`, `archive-evidence.sh`; plan.sh
   metadata (commit SHA, private account/Region record, IAM summary); smoke-test idempotency;
   SWO-9, SWO-10, SWO-11 (m4 verified read-only with aws-docs before the first neptune plan).
5. service-engineer (+ storage-engineer, rag-engineer, separate work orders): SWO-1, SWO-2
   (SWO-3 if approved) — if the human places them in Phase 13.
6. test-engineer: independent stub-based tests for the new scripts and changes; clean-checkout run
   of `check.sh`.
7. documentation-engineer: reproduction instructions that call the same scripts (gate item 5).
8. Orchestrator full `sbt -batch check`; code-reviewer review; human runs `plan.sh` (read-only)
   and any approved cloud step.

Safe parallelism: only read-only agents (code-reviewer, Explore-type lookups) in parallel, and only
while no editing agent runs and the marker is current. Editing agents stay serial.

### B.5 Human decisions needed before Phase 13

1. Whether SWO-1/SWO-2 (and SWO-3) are inside Phase 13.
2. Which non-destructive scripts may run against AWS in Phase 13, and the cost cap (proposal: only
   read-only `plan.sh` reruns and `--dry-run` forms; real smoke, pipeline and experiment runs in
   Phases 14-15).
3. Evidence archive destination (repository directory with redaction vs approved S3 prefix).
4. Optional GitHub Actions (proposal: none, or one workflow that calls `check.sh` with no secrets).
5. Packaging: Docker as a prerequisite; whether ECR push stays in deploy.sh.
6. Experiment manifest format and approval mechanism (proposal: approval file under
   `docs/agent-runs/`, as the other scripts).
7. plan.sh target-account record (proposal: full value only in the private plans directory).
8. m-C: document the rollback path only, or `skip_destroy = true`.
9. Clean-checkout verification method (fresh clone in a scratch directory).
10. Whether `check.sh` runs `terraform init -backend=false` (provider downloads) and requires
    Terraform as a documented prerequisite.
11. Budget allocation across Phases 14-16 within $25.
12. Optional factory-engineer review of the Phase 12 guard over-blocks (glob words, script names).
