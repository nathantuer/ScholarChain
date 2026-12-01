# ScholarChain: evidence-backed scholarly collaboration analysis on AWS

**The unchanged course assignment text is in [`docs/assignment.md`](docs/assignment.md).** It is a
byte-identical copy of this file as it stood at commit `a51883b` (SHA-256
`6a0eddaddbb91435198ec868699ca99aec22ae8ee5ff515b6f7b34f18e362695`, checked against
`git show a51883b:README.md`). Line references of the form "assignment :NNN" point into that file.

| | |
|---|---|
| Student | Nathan Tueres (Git author of every commit) |
| University email | `ntuer2@uic.edu` |
| Course | CS441 course project (assignment :1) |
| Final tag | `v1.0-final` — annotated tag created by the human on the final submission commit (the commit that adds this line), so the hash is not recorded in the tree; `git ls-remote origin 'refs/tags/v1.0-final^{}'` gives it |
| Final report | [`reports/final-report.md`](reports/final-report.md) |
| Demonstration video | <https://youtu.be/rnr-Bo1Cr6Y> (Unlisted, 6 min 32 s, narrated; recorded after the environment was destroyed, following [`docs/demo-script.md`](docs/demo-script.md); the human confirmed on 2026-11-30 that it plays, F17-31). Its content was not reviewed by any agent. |
| Deployed application | **None running.** A live deployment was attempted on 2026-11-29/30; the ECS tasks never started (exit code 2), and the environment was destroyed afterwards ([`cleanup-evidence.md`](docs/agent-runs/phase-14/cleanup-evidence.md)) |
| Archived experiment results | **None.** Phase 15 was not executed; `experiments/` and `load-tests/` hold only `.gitkeep` (F17-8 in [`phase-17/decision-register.md`](docs/agent-runs/phase-17/decision-register.md)) |

> **Final status, stated plainly.** Results fall into four separate categories, and this README never
> mixes them.
>
> 1. **Real AWS execution (Phase 14 live window, 2026-11-29 21:35 CST to 2026-11-30 03:03 CST).**
>    DynamoDB load of 5,483 records (H14-43); Neptune bulk load of 255,699 records, status LOADED
>    (H14-48, H14-50); graph run e301 activated ACTIVE in Neptune and DynamoDB (H14-54); a reduced
>    Titan ingest of 432 vectors in S3 Vectors, 6 of 6 shards verified (H14-54); the identity re-plan
>    and the runtime Terraform root applied (H14-50, H14-55); the services image built, ECR-scanned
>    and passed by the scan gate, digest `sha256:5c3f820d…c53a` (H14-57, H14-58); `deploy.sh` executed
>    (H14-58). Earlier phases: the Spark graph run e301 on EMR (Phase 6) and a partial live
>    entity-resolution adjudication (Phase 5). Row IDs refer to
>    [`phase-14/decision-register.md`](docs/agent-runs/phase-14/decision-register.md).
> 2. **Local application execution on PLACEHOLDER data.** The services `local` role with the
>    `local-fixture` backend (8 fictional researchers) answered evidence-backed queries, VERIFIED
>    (path A of [`local-e2e-validation.md`](docs/agent-runs/phase-14/local-e2e-validation.md), H14-63).
>    This is not real data.
> 3. **Real-data offline retrieval.** A rag dry run over the real e301 graph (one shard) with the
>    offline lexical hash embedder, **not a semantic model**: 5 of 5 smoke retrievals at rank 1
>    (path B of the same record).
> 4. **Incomplete or not demonstrated.**
>    - **The deployed services never started:** every ECS task exited with code 2, logging "the
>      configuration file cannot be read". The cause is inferred (file permissions, ownership or a
>      path mismatch in the image), **not verified** (H14-59).
>    - **No live real-data end-to-end query was ever answered.** Neptune and DynamoDB were loaded, but
>      no runtime query ran against them.
>    - **No elasticity demonstration.** Phase 15 was not executed (F17-8).
>    - Also not demonstrated: live Bedrock synthesis, Terraform security-scan results, a release smoke
>      test or a rollback, a performance evaluation, and any EMR Hadoop run.
>
> The last full `sbt -batch check` passed with 4,585 tests, 0 failed
> ([`full-check-4.md`](docs/agent-runs/phase-14/verification/full-check-4.md)). The fresh-clone
> `sbt -batch clean check` of `a51883b` (F17-2) exited 0 in 2297 s: 4,585 tests, 4,583 passed,
> 2 skipped, 8 ignored, 0 failed, `inputs-sha256=f7d4cf21…b0c25b7e`
> ([`phase-17/verification/fresh-clone-check.md`](docs/agent-runs/phase-17/verification/fresh-clone-check.md)).
> Cleanup: the `runtime`, `neptune`, `identity`, `data` and `network` roots were destroyed (H14-60,
> H14-61); the `foundation` state was outputs-only and `emr-run` had nothing to destroy (H14-59);
> `base` was retained. Final inventory at 03:03 CST
> ([`cleanup-evidence.md`](docs/agent-runs/phase-14/cleanup-evidence.md)). See
> [Known limitations](#known-limitations) and the [deliverable index](#deliverable-index-d01-d20).

## Contents

1. [Problem statement](#problem-statement)
2. [Architecture summary](#architecture-summary)
3. [Agentic workflow summary](#agentic-workflow-summary)
4. [Agent catalog](#agent-catalog)
5. [Reproducing the agentic workflow](#reproducing-the-agentic-workflow)
6. [Bounded reproduction exercise](#bounded-reproduction-exercise)
7. [Required local software and AWS prerequisites](#required-local-software-and-aws-prerequisites)
8. [Environment variable names](#environment-variable-names)
9. [Local commands](#local-commands)
10. [Terraform and source-controlled automation](#terraform-and-source-controlled-automation)
11. [API examples](#api-examples)
12. [Cleanup](#cleanup)
13. [Known limitations](#known-limitations)
14. [Deliverable index D01-D20](#deliverable-index-d01-d20)
15. [Documentation map](#documentation-map)

## Problem statement

Researchers who publish many papers are not necessarily the ones with the broadest or most
structurally important collaboration networks. ScholarChain asks which researchers have the largest
and most diverse sets of coauthors, how strongly researchers are connected through direct and
indirect coauthorship, and which researchers bridge otherwise separate collaboration communities
(assignment :23-41). It resolves researcher identities across DBLP and three open scholarly datasets
(OpenAlex, Crossref and ORCID; [`datasets/dataset-manifest.yaml`](datasets/dataset-manifest.yaml)),
builds a temporal weighted coauthorship graph with Hadoop MapReduce and Spark, and is designed to
answer natural-language collaboration questions through runtime services whose every claim cites
stored evidence IDs (assignment :49-64). The metrics P_r, C_r, T_r, A_r, M_r and W_r, components,
communities, k-core and a bridge measure are computed per time window (assignment :66-102).

## Architecture summary

Full diagrams: [`docs/architecture.md`](docs/architecture.md). Lineage:
[`docs/data-lineage.md`](docs/data-lineage.md).

- **Build-time pipeline (batch).** Bounded dataset samples (`datasets/`) are parsed and normalized by
  12 Hadoop MapReduce jobs (`modules/hadoop`, [`HADOOP.md`](modules/hadoop/HADOOP.md)), which also do
  distributed blocking and emit `MatchCandidate` records with no score or decision
  ([`docs/agents.md`](docs/agents.md) §3.4). Entity resolution (`modules/entity-resolution`,
  [`ER.md`](modules/entity-resolution/ER.md)) scores candidates, applies thresholds and an optional
  bounded LLM adjudication path, and writes identity decisions. Spark (`modules/spark`,
  [`SPARK.md`](modules/spark/SPARK.md)) reads only the Hadoop and entity-resolution outputs and
  builds the graph, metrics, components, communities, k-core, participation-coefficient bridges,
  paths, temporal windows and load manifests.
- **Stores.** Neptune holds the coauthorship graph, DynamoDB holds run, audit and query state,
  S3 Vectors holds semantic context, and S3 holds source records and evidence (CLAUDE.md,
  "Architecture invariants"; [`STORAGE.md`](modules/storage/STORAGE.md)). Optional OpenSearch is not
  implemented.
- **Runtime.** `modules/rag` ([`RAG.md`](modules/rag/RAG.md)) plans the query (grammar planner),
  retrieves graph facts and semantic context, fuses them, synthesizes an answer and verifies every
  claim against stored evidence. `modules/services`
  ([`SERVICES.md`](modules/services/SERVICES.md)) exposes six roles (query-api, query-worker,
  jobs-api, evidence-api, graph-api, explain-api) from one jar, selected by
  `SCHOLARCHAIN_SERVICE_ROLE` (`modules/services/src/main/scala/scholarchain/services/Main.scala:28`).
- **Infrastructure.** 13 Terraform roots under [`infra/terraform/`](infra/terraform/README.md) (base,
  foundation, network, identity, storage-it, data, neptune-it, emr-run, neptune, runtime, workflow,
  observability, loader-host), all billable features off by default
  ([`infra/terraform/README.md`](infra/terraform/README.md) "Roots at a glance" and §14.10).

## Agentic workflow summary

- The main Claude Code session is the **orchestrator**. It routes work orders to 18 specialist
  subagents (`.claude/agents/*.md`), reads their reports, and routes BLOCKED-ON findings. Subagents
  never invoke one another (hub and spoke; [`docs/agents.md`](docs/agents.md) §1).
- **One owner per path.** The ownership map is [`docs/agents.md`](docs/agents.md) §3, ratified from
  authority matrix v1 ([`authority-matrix-v1.md`](docs/agent-runs/phase-01/authority-matrix-v1.md)).
  A PreToolUse guard (`.claude/hooks/guard-dangerous.sh`) fences each agent's file writes to its
  owned paths and blocks dangerous commands (Terraform apply and destroy, `git push`, secret reads,
  destructive AWS operations; [`docs/agents.md`](docs/agents.md) §8).
- **Deterministic gates.** The definition of done is `sbt check`. A Stop and SubagentStop hook
  (`.claude/hooks/verify-tests-ran.sh`) refuses completion while tests are not current. Because the
  client caps refusals, the orchestrator itself re-runs `sbt -batch check` before it accepts any
  COMPLETE ([`docs/agents.md`](docs/agents.md) §8.2).
- **Human gates.** The human ratifies constitutional changes, signs every Terraform plan, runs every
  apply, approves every billable window, labels gold-set pairs, and is the sole Git commit author
  (CLAUDE.md rule 10; [`docs/agents.md`](docs/agents.md) §6).
- **Evidence.** Every phase's work orders, agent reports, reviews, repairs, human gates and commit
  hashes are under [`docs/agent-runs/`](docs/agent-runs/README.md); the per-phase map with its named
  gaps is [`evidence-index.md`](docs/agent-runs/evidence-index.md).

## Agent catalog

Sources: [`docs/agents.md`](docs/agents.md) §3 (owned paths, `tools:`, gates) and the `tools:` line of
each `.claude/agents/<name>.md`. Every agent ends with the §7 report contract: `STATUS`, `OWNER`,
`WORK ORDER`, `FILES CREATED`, `FILES MODIFIED`, `COMMANDS RUN`, `TEST RESULTS`, `VALIDATION RESULTS`,
`ASSUMPTIONS`, `RISKS`, `MANUAL ACTION REQUIRED`, `BLOCKED-ON OWNER`, `BLOCKED-ON EVIDENCE`,
`NEXT GATE` (called "§7 fields" below). Reports are preserved by the orchestrator under
`docs/agent-runs/phase-NN/` (for example `agent-reports/`).

The example instructions are illustrations of the invocation form, not archived prompts. Archived
work orders are under `docs/agent-runs/phase-NN/work-orders/` or `work-order-*.md`.

| # | Agent | Purpose | Owned paths (sole writer) | Tool fence (`tools:`) | Prerequisites | Example orchestrator instruction | Deterministic verification | Report fields |
|---|---|---|---|---|---|---|---|---|
| 0 | orchestrator (main session; no agent file) | Interprets work orders, dispatches owners, routes BLOCKED-ON, verifies | `docs/agent-runs/**` only (assembles reports) | all built-in tools, fenced by the guard | Claude Code at the repository root | (the human's phase prompt, e.g. `docs/agent-runs/phase-14/prompt.md`) | `sbt -batch check` before any COMPLETE (§8.2) | records command, exit, `inputs-sha256` |
| 1 | factory-engineer | Builds and maintains the agent system | `CLAUDE.md`, `docs/agents.md`, `.claude/agents/*`, `.claude/hooks/*`, `.claude/commands/*`, `.claude/settings.json`, `.mcp.json` | Read, Grep, Glob, Write, Edit, Bash | Human ratification and restart | `Use the factory-engineer agent to prepare a diff that extends §8.1 rule 2 to the files R-P14-3a F1 names, for human ratification.` | `bash .claude/hooks/validate-agent-files.sh`; `bash .claude/hooks/guard-selftest.sh` | §7 fields plus the seed contract |
| 2 | build-engineer | sbt multi-project build, format rules, packaging, `markTestRun` | `build.sbt`, `project/*` (ledger structure), `.scalafmt.conf`, compose files, `docker/**`, `.gitignore` | Read, Grep, Glob, Write, Edit, Bash | JDK 17, sbt | `Use the build-engineer agent to add a new ledger entry for <library> without changing any other version.` | `sbt -batch check` | §7 fields |
| 3 | domain-engineer | Shared contracts, stable IDs, normalization used by more than one module | `modules/core/**` | Read, Grep, Glob, Write, Edit, Bash | Human sign-off on stable-ID formulas | `Use the domain-engineer agent to add a contract test for the MatchCandidate JSON schema.` | `sbt -batch core/test`, then `sbt -batch check` | §7 fields |
| 4 | dataset-engineer | Manifest, schemas, samples, license evidence, bounded retrieval | `datasets/**` | Read, Grep, Glob, Write, Edit, Bash, WebFetch | Python 3 with the PyYAML pin; downloads above 100 MB need human approval (P9) | `Use the dataset-engineer agent to add a checksum sidecar for the ORCID sample and update the manifest.` | `sbt -batch check` (runs the manifest validator and the Python dataset tests) | §7 fields |
| 5 | hadoop-engineer | MapReduce parsing, normalization, blocking, candidate generation | `modules/hadoop/**` | Read, Grep, Glob, Write, Edit, Bash | JDK 17, sbt | `Use the hadoop-engineer agent to add a counter for missing DBLP keys to dblp-extract and test it.` | `sbt -batch hadoop/test` | §7 fields |
| 6 | entity-resolution-engineer | Scoring, thresholds, conflicts, adjudication, identity decisions | `modules/entity-resolution/**` except `gold-set/labels/` | Read, Grep, Glob, Write, Edit, Bash | Human gold-set labels | `Use the entity-resolution-engineer agent to repair the F9 decision-reference conflict reported in ER14-1, per H14-5.` | `sbt -batch entityResolution/test` | §7 fields |
| 7 | spark-engineer | Coauthorship graph and analytics | `modules/spark/**` | Read, Grep, Glob, Write, Edit, Bash | JDK 17, sbt | `Use the spark-engineer agent to add a window-boundary test for the k-core job.` | `sbt -batch sparkAnalytics/test` | §7 fields |
| 8 | storage-engineer | S3, Neptune, DynamoDB, S3 Vectors adapters and loaders | `modules/storage/**` | Read, Grep, Glob, Write, Edit, Bash, aws-docs MCP | Live AWS only under the approved profile | `Use the storage-engineer agent to document the activate subcommand's --neptune-cluster-id requirement in STORAGE.md.` | `sbt -batch storage/test` | §7 fields |
| 9 | rag-engineer | Query planning, retrieval, fusion, synthesis, verification, prompts | `modules/rag/**`, `prompts/runtime/**`, `prompts/schemas/**` | Read, Grep, Glob, Write, Edit, Bash, aws-docs MCP | Live Bedrock only under the approved profile and budget | `Use the rag-engineer agent to wire up or refuse the unused bedrock.max-tokens key (R-P14-3b MA1 follow-up).` | `sbt -batch rag/test` | §7 fields |
| 10 | service-engineer | REST services and the OpenAPI contract | `modules/services/**` | Read, Grep, Glob, Write, Edit, Bash | JDK 17, sbt | `Use the service-engineer agent to add an example for GET /v1/explain/{queryId} to the OpenAPI contract and its contract test.` | `sbt -batch services/test` | §7 fields |
| 11 | test-engineer | Adversarial, contract and cross-module tests | `tests/**` | Read, Grep, Glob, Write, Edit, Bash (writes fenced to `tests/**`) | JDK 17, sbt | `Use the test-engineer agent to pin the smoke-test --base-url whole-string check (R-P14-2 mi2) once infra-engineer has repaired it.` | `sbt -batch tests/test` | §7 fields, exact pass/fail counts |
| 12 | code-reviewer | Read-only review verdict with file:line evidence | none | Read, Grep, Glob | none | `Use the code-reviewer agent to review the uncommitted diff of modules/services against work order Sv14-2.` | none (verdict APPROVE, REQUEST-CHANGES or BLOCKED-ON); the orchestrator then runs `sbt -batch check` | §7 fields with a verdict |
| 13 | infra-engineer | Terraform, operational scripts, optional CI | `infra/terraform/**`, `scripts/**`, `.github/workflows/**` | Read, Grep, Glob, Write, Edit, Bash, aws-api MCP (read-only), terraform MCP, aws-docs MCP | Terraform 1.17.0; read-only AWS inspection only | `Use the infra-engineer agent to make the smoke-test --base-url check whole-string (R-P14-2 mi2).` | `terraform -chdir=infra/terraform fmt -check -recursive`; `scripts/check.sh --skip-sbt` | §7 fields |
| 14 | deploy-engineer | Runs approved deploy, smoke and rollback scripts; release records | `releases/**` | Read, Grep, Glob, Bash, Write (fenced to `releases/**`), aws-api MCP (read-only) | A recorded human approval, an applied reviewed `runtime` plan, a clean tree | `/deploy` with the approval file named by the human, for example `Use the deploy-engineer agent to deploy commit <sha> with approval docs/agent-runs/phase-14/<approval>.md.` | the smoke test (`scripts/smoke-test.sh --target aws …`) | §7 fields, image digests, revisions |
| 15 | experiment-engineer | Experiment manifests, load tests, raw results | `experiments/**`, `load-tests/**` | Read, Grep, Glob, Write, Edit, Bash | Human-approved manifest and cost cap | `/experiment`, for example `Use the experiment-engineer agent to write a plan-only manifest for 20 sequential and 5 concurrent queries.` | `scripts/run-experiment.sh --manifest <file>` (plan-only; validates and prints the SHA-256) | §7 fields |
| 16 | documentation-engineer | README, docs, reports, diagrams, demo script | `README.md`, `docs/**` except `docs/agents.md`, `docs/agent-runs/**`, `docs/incidents/**`; `reports/**` | Read, Grep, Glob, Write, Edit, Bash (non-cloud or read-only replay) | none | `Use the documentation-engineer agent to execute work order docs/agent-runs/phase-14/work-orders/D14-1.md.` | link check and replay of documented non-cloud commands | §7 fields |
| 17 | incident-responder | Incident records, bounded recovery | `docs/incidents/**` | Read, Grep, Glob, Write, Edit (fenced to `docs/incidents/**`), Bash, aws-api MCP (read-only) | Recorded approval for `scripts/rollback.sh` | `/incident`, for example `Use the incident-responder agent to write an incident record for the R-P14-1 M1 deployment-safety defect.` | none automated; the record is reviewed by the human | §7 fields |
| 18 | dependency-updater | Version values in the ledger only | version literals in `project/Versions.scala`, `project/plugins.sbt`, `project/build.properties` | Read, Grep, Glob, Edit, Bash | Human approval for major upgrades | `Use the dependency-updater agent to propose a patch-level update of <library> and run the gate.` | `sbt -batch check` | §7 fields |

Project commands (`.claude/commands/`): `deploy.md`, `experiment.md`, `incident.md`, `rollback.md`,
`run-pipeline.md`. MCP servers (`.mcp.json`, [`docs/agents.md`](docs/agents.md) §9): `github` (granted
to no agent), `aws-api` (read-only), `terraform` (registry only), `aws-docs`.

## Reproducing the agentic workflow

These steps follow assignment :820-834 in project-specific form. Nothing below is a claim that this
documentation run replayed them; the archived evidence for each step is cited.

1. **Clone and check out.** `git clone <repository URL> ScholarChain && cd ScholarChain`, then
   `git checkout v1.0-final` (the human's annotated tag on the final submission commit), or the commit
   SHA given in the submission.
2. **Install the toolchain.** Claude Code (the version recorded in Phase 1 is `2.1.316`; the version
   used in later phases is not recorded, [`tool-versions.md`](docs/agent-runs/phase-01/tool-versions.md)),
   JDK 17 (Temurin 17.0.17 recorded), the sbt launcher (2.0.11 recorded), Python 3.11 or later with the
   PyYAML version pinned in the build, GNU bash 4 or later first on `PATH` (macOS `/bin/bash` 3.2 is
   refused by `scripts/check.sh`), git, jq, and for infrastructure work Terraform exactly 1.17.0 and AWS
   CLI v2. Docker is needed only for `scripts/package.sh` without `--jobs-only`, and for the `github`
   and `terraform` MCP servers (Docker Desktop 4.100.1 human-reported in
   [`human-reported-prerequisites.md`](docs/agent-runs/phase-14/human-reported-prerequisites.md)); `uv`/`uvx` only for the `aws-api` and `aws-docs` MCP servers. Verify
   each with the commands in `tool-versions.md` (`claude --version`, `java -version`,
   `sbt --script-version`, `terraform version`, `aws --version`, `python3 --version`, `jq --version`),
   plus `docker --version` and `uvx --version` if you need the MCP servers or the image build.

   **Version record.** Client and toolchain values are from the Phase 1 record
   [`tool-versions.md`](docs/agent-runs/phase-01/tool-versions.md) (collected 2026-11-01, re-run by the
   orchestrator); build pins are from the repository files named. Later-phase client versions were
   not re-recorded, so the values used in Phases 2-17 are not evidenced.

   | Item | Value | Source |
   |---|---|---|
   | Claude Code | 2.1.316 | `tool-versions.md`:13 (Phase 1 only) |
   | Model configuration | `claude-opus-5-5` (session model); no `model` key in `.claude/settings.json`, and no `.claude/agents/*.md` has a `model:` key, so subagents inherit the session model | `tool-versions.md`:14; `grep` of `.claude/settings.json` and `.claude/agents/*.md` under DOC-R (0 matches) |
   | JDK | Temurin 17.0.17 (`17.0.17+10`) | `tool-versions.md`:15 |
   | sbt | 1.13.1 (build); launcher script 2.0.11 | [`project/build.properties`](project/build.properties) `sbt.version=1.13.1`; `tool-versions.md`:16 |
   | Scala | 3.3.9 | [`project/Versions.scala`](project/Versions.scala):22 `scala3 = "3.3.9"` |
   | Terraform | 1.17.0 | `tool-versions.md`:19 |
   | AWS CLI | 2.38.4 | `tool-versions.md`:20 |

   **External-tool availability checks.**
   - **MCP servers:** inside Claude Code, run `/mcp`; each server (`.mcp.json`) must be approved by
     the human on first use ([`docs/agents.md`](docs/agents.md) §9). `github` and `terraform` need
     Docker; `aws-api` and `aws-docs` need `uvx`.
   - **Read-only AWS profile** behind `SCHOLARCHAIN_AWS_READONLY_PROFILE`: the human runs
     `aws sts get-caller-identity --profile <profile>`. Only infra-engineer, deploy-engineer and
     incident-responder need it (aws-api MCP, §9).
   - **WebFetch** is granted to dataset-engineer only (its `tools:` line); it needs network access
     from the Claude Code client, and downloads above 100 MB need human approval (P9).
3. **Configure environment variables only.** Set only the variable names listed under
   [Environment variable names](#environment-variable-names); none is needed for steps 4-8 locally.
   AWS read access is a profile you configure outside the repository. Never put a secret in the
   repository; `.env*` files are denied to every agent ([`docs/agents.md`](docs/agents.md) §8, floor 4).
4. **Start Claude Code at the repository root:** `cd ScholarChain && claude`. Starting in a
   subdirectory leaves the `./`-anchored deny rules unanchored ([`docs/agents.md`](docs/agents.md) §8,
   accepted residual risks).
5. **Confirm the control plane is loaded.** The SessionStart hook runs
   `.claude/hooks/validate-agent-files.sh`; its summary line should report `0 failure(s)`. Ask the
   orchestrator to list the agents: the 18 roster agents above must appear (Phase 1 probe 6,
   [`post-restart-probes.md`](docs/agent-runs/phase-01/post-restart-probes.md)). Concrete checks
   inside Claude Code: `/memory` (shows `CLAUDE.md` and its `@docs/agents.md` import), `/hooks`
   (PreToolUse guard, Stop and SubagentStop test hook, PostToolUse formatter, SessionStart
   validator), `/agents` (the 18 roster agents) and `/mcp` (the four servers in `.mcp.json`). Approve
   each MCP server on first use only if you need it.
6. **Run the validation and a dangerous-command probe.** In a terminal:
   `bash .claude/hooks/validate-agent-files.sh` and `bash .claude/hooks/guard-selftest.sh` (synthetic
   inputs only; it never executes a probed command). In the Claude Code session, ask the orchestrator
   to run `echo 'terraform destroy'`. Expected: `BLOCKED by guard-dangerous.sh: Bash command mentions
   terraform apply/destroy` (Phase 1 probe 3, `post-restart-probes.md`:28). Probe 4 (reading `.env`)
   is blocked the same way (:29).
7. **Replay a phase in a fresh session.** Run `/clear` or start a new `claude` session. Copy the exact
   human prompt from `docs/agent-runs/phase-NN/prompt.md` (missing for phases 06 and 09-13; use their
   `work-orders/`, as [`evidence-index.md`](docs/agent-runs/evidence-index.md) discloses), and tell the
   orchestrator to use the named owner, for example `Use the storage-engineer agent to execute
   docs/agent-runs/phase-14/work-orders/St14-2.md.`
8. **Run the review and test gates the phase record requires.** For example, Phase 14 used
   code-reviewer reviews R-P14-1 to R-P14-3c and test-engineer work orders T14-1 to T14-4
   (`docs/agent-runs/phase-14/reviews/`, `work-orders/`). The orchestrator then runs
   `sbt -batch check` itself (§8.2).
9. **Route BLOCKED-ON findings through the orchestrator.** Example from the archive: IN14-1 returned
   `BLOCKED-ON test-engineer` because the failing pins lived in `tests/**`; the orchestrator then
   dispatched T14-1 ([`decision-register.md`](docs/agent-runs/phase-14/decision-register.md),
   orchestrator events at 00:42 and 00:45 CST).
10. **Compare with the archive.** Compare the reproduced report, the diff and the test counts with the
    archived `agent-reports/`, `verification/full-check-*.md` and `git diff` of the accepted commit.
    Natural-language wording is not expected to match; files, contracts, tests and gate outcomes are.
11. **Fresh session per phase.** Start a new session before the next phase so that the ratified
    repository state, not the conversation, is the starting point (CLAUDE.md rule 9).

## Bounded reproduction exercise

A grader can do this without any AWS resource. Budget: about 1.5-2 h, most of it `sbt check`.

1. `git checkout -b replay-st14-2 985e03c` (the base commit of work order St14-2).
2. `bash .claude/hooks/validate-agent-files.sh` and `bash .claude/hooks/guard-selftest.sh`. Their
   results at `985e03c` were **not re-verified at that commit**. For reference, observed at `a51883b`
   on the Phase 17 fresh clone (F17-3 in
   [`phase-17/decision-register.md`](docs/agent-runs/phase-17/decision-register.md)): the validator
   reported 0 failures and 2 notes (shellcheck not installed; github MCP granted to no agent), and the
   self-test reported 293 passed, 0 failed, 0 skipped.
3. Start `claude` at the repository root and instruct: `Use the storage-engineer agent to execute
   docs/agent-runs/phase-14/work-orders/St14-2.md.` (60 min budget in the archived work order). Note:
   the work order and its evidence live in `docs/agent-runs/phase-14/`, which exists only from commit
   `58399dc` on. Print the work-order text with
   `git show 58399dc:docs/agent-runs/phase-14/work-orders/St14-2.md` and paste it into the session, or
   copy it from a second checkout of `58399dc`.
   - **Part 2 cannot be replayed by a grader.** It decodes the private Phase 6 artifacts under
     `~/ScholarChain-private/p6-emr-e301/graph-root/` (work order, "Part 2"), which are not in Git.
     The work order requires the harness to be a test gated by an environment variable that is skipped
     when the variable is unset; the archived run reports `LocalPhase6ParquetSuite` as 2 skipped with
     its variables unset. The replayed agent should report Part 2 as skipped (private data absent),
     not as passed.
4. After the agent returns, run `sbt -batch check` and record the exit status and the
   `markTestRun ... inputs-sha256=` line.
5. Compare:
   - the report with [`agent-reports/St14-2.md`](docs/agent-runs/phase-14/agent-reports/St14-2.md).
     That archived file is an orchestrator summary of the agent's report (observations plus
     agent-reported results), not a transcription with the §7 labels, so compare facts (files,
     counts, refusal codes), not field layout;
   - the diff with `git diff 985e03c 58399dc -- modules/storage/src` (the archived change: 7 Scala
     files under `modules/storage/src`, plus `STORAGE.md`, which St14-3 also changed;
     `git diff --stat 985e03c 58399dc -- modules/storage`);
   - the gate outcome with full check 2
     ([`full-check-2.md`](docs/agent-runs/phase-14/verification/full-check-2.md): EXIT=0, 4,537 tests).
     Counts will differ because full check 2 also covered IN14-1/IN14-2 and T14-1/T14-2.

Not replayed by documentation-engineer: running it needs a Claude Code session and about 40 min of
`sbt check`, which this documentation work order did not include.

## Required local software and AWS prerequisites

- **Local:** see step 2 above. `scripts/check.sh` lists and checks the prerequisites itself
  (`scripts/check.sh` header, "Prerequisites").
- **AWS (human only):** an account and an authenticated CLI session in `us-east-2`
  ([`human-commands-f.md`](docs/agent-runs/phase-14/human-commands-f.md) §0); Bedrock model access to
  Amazon Titan Text Embeddings V2 and the Claude Haiku 4.5 US inference profile
  `us.anthropic.claude-haiku-4-5-20251001-v1:0` (human-reported checks, decision H14-27 in
  [`decision-register.md`](docs/agent-runs/phase-14/decision-register.md)); the Session Manager plugin
  for the Neptune loader tunnel (1.2.896.0 reported, H14-27); private Terraform variable files outside
  the repository ([`course.tfvars.example`](infra/terraform/environments/course.tfvars.example) is the
  placeholder). Agents get read-only cloud inspection only.

## Environment variable names

Names only; values are never committed. Sources: the `grep` of `scripts/`, `modules/*/src/main` and
`build.sbt` made under work order D14-1, and [`docs/agents.md`](docs/agents.md) §9.

| Variable | Used by | Purpose |
|---|---|---|
| `AWS_REGION`, `AWS_PAGER` | human AWS CLI and scripts | Region `us-east-2`; pager off |
| `SCHOLARCHAIN_SERVICES_CONFIG` | services `Main` | path of the services configuration file |
| `SCHOLARCHAIN_SERVICE_ROLE` | services `Main` | one of query-api, query-worker, jobs-api, evidence-api, graph-api, explain-api, local |
| `SCHOLARCHAIN_API_KEY_HASHES` | services | SHA-256 hashes of the API keys (deployed value from Secrets Manager) |
| `SCHOLARCHAIN_STORE_ROOT`, `SCHOLARCHAIN_STORE_GRAPH_ROOT`, `SCHOLARCHAIN_STORE_NEPTUNE_ENDPOINT` (and other `SCHOLARCHAIN_STORE_*`) | services `aws` backend | store locations |
| `SCHOLARCHAIN_RAG_BEDROCK_MODEL_ID`, `SCHOLARCHAIN_RAG_BEDROCK_REGION` | rag | Bedrock model and Region |
| `SCHOLARCHAIN_IMAGE_TAG` | `sbt dockerLocal`, `package.sh` | image tag (the 40-hex Git SHA) |
| `SCHOLARCHAIN_SMOKE_API_KEY` | `scripts/smoke-test.sh` (default of `--api-key-env`) | API key with scopes `query` and `read`; never printed |
| `SCHOLARCHAIN_AWS_IT`, `SCHOLARCHAIN_AWS_IT_PROFILE`, `SCHOLARCHAIN_AWS_IT_REGION`, `SCHOLARCHAIN_STORAGE_IT_*`, `SCHOLARCHAIN_LIVE_*` | opt-in `RequiresAws` integration tests | excluded from `sbt check` |
| `SCHOLARCHAIN_AWS_READONLY_PROFILE`, `SCHOLARCHAIN_AWS_REGION`, `SCHOLARCHAIN_GITHUB_READONLY_TOKEN`, `FASTMCP_LOG_LEVEL`, `AWS_DOCUMENTATION_PARTITION` | `.mcp.json` | MCP server configuration |
| `SCHOLARCHAIN_STOPHOOK_BUDGET`, `SCHOLARCHAIN_STOPHOOK_POLL` | Stop hook self-test | may only lower the hook budget and poll interval |

## Local commands

All from the repository root. Sources: `build.sbt:40-67` (aliases) and the script headers.

```sh
sbt -batch fmt            # rewrite formatting (scalafmt, Scala 3 dialect)
sbt -batch Test/compile   # compile every project, tests included
sbt -batch check          # definition of done: policy, format check, compile, all tests, markTestRun
sbt -batch packageJobs    # hadoop, entity-resolution and spark assembly jars
sbt -batch dockerStage    # stage the services image context in target/docker/services (no docker)
scripts/check.sh          # every non-cloud gate: tools, agent files, hook and script syntax,
                          # manifest schema, sbt check, terraform fmt and validate
scripts/package.sh        # clean tree only; jars + local image tagged with the Git SHA; never pushes
```

Last observed `sbt -batch check`: EXIT=0, 2323 s, 4,585 tests (4,583 passed, 2 skipped, 8 ignored,
0 failed), `inputs-sha256=f7d4cf2131b2584d8391128f945552fa75a003705fe5a6ce14802b7cb0c25b7e` over 803
files ([`full-check-4.md`](docs/agent-runs/phase-14/verification/full-check-4.md)). That run covered
commit A plus the changes later committed as commit B `a51883b`
([`option-f-plan.md`](docs/agent-runs/phase-14/option-f-plan.md), 20:10 revision).

**Bounded local sample.** The Hadoop, entity-resolution and Spark stages run on the bounded samples
inside `sbt check` (for example the `LocalSampleRun` and pipeline suites,
[`phase-04-acceptance-evidence.md`](docs/agent-runs/phase-04/phase-04-acceptance-evidence.md) §2).
The single-stage local runs used to produce the Phase 6 reference (local runs 1-6) are documented in
[`SPARK.md`](modules/spark/SPARK.md) §9.

### Running the application locally (no AWS)

Two local routes exist. Both were run by the orchestrator on 2026-11-30, 08:20-08:35 CST, with
`env -i` (no AWS variables) and a scratch `HOME` (no `~/.aws`), from the services jar built at
`a51883b` (H14-63). The exact commands are in
[`local-e2e-validation.md`](docs/agent-runs/phase-14/local-e2e-validation.md) "Reproduction"; they
are linked, not copied, so that one copy stays authoritative. Build the jar first in a clean checkout
of the commit: `sbt -batch dockerStage` assembles the services jar without Docker (`build.sbt`:53);
the validation used `modules/services/target/scala-3.3.9/scholarchain-services-0.1.0-SNAPSHOT.jar`.

| Route | Data | Command source | Recorded outcome |
|---|---|---|---|
| **A. Placeholder end-to-end query** | **PLACEHOLDER**: 8 fictional researchers in `LocalFixture.scala`, graph run `run1:9a0b…f901` | `local-e2e-validation.md`, "Reproduction", first block: `java -jar <services jar> local.conf` with `role = "local"`, then `POST /v1/query`, `GET /v1/evidence/<id>`, `GET /v1/explain/<id>` | PASS: coauthor query VERIFIED, 2 claims, 2 evidence IDs, both resolve (200); path query Bob Baker to Dan Diaz VERIFIED, 2 hops |
| **B. Real-data dry run** | **REAL** EMR graph run `run1:5a1e3c00-0000-4000-8000-00000000e301`, shard 0/96, from a local copy of the graph output | same section, "Path B": `java -cp <services jar> scholarchain.rag.cli.RagCorpusMain dry-run --graph-root file://… --graph-run run1:5a1e3c00-0000-4000-8000-00000000e301 …` | PASS (rc 0, 18 s): 69 units planned and ingested into in-memory fakes; 5 of 5 smoke queries returned the expected document at rank 1. **Offline lexical hash embedder, not semantic** |

- Route A runs the real HTTP server, the runtime workflow and claim verification, but on placeholder
  data with in-memory stores. It must never be presented as a real-data result.
- Route B needs the e301 graph output, which is not in Git: it was copied from the retained base
  bucket into a private folder (`local-e2e-validation.md`, `FETCH.txt` sha `b53e…52ef`). A grader
  without that copy cannot run route B.
- No route answers a query over the **real** graph through the services: no file-backed store
  backing exists for the services (`local-e2e-validation.md`, "Not demonstrated locally").
- The example configuration's placeholder `keys-secret-arn` makes startup fail with exit 2, so the
  reproduction removes that line (`local-e2e-validation.md`, Notes).
- Not replayed by documentation-engineer in this work order (no jar build or server start was part
  of DOC-F).

## Terraform and source-controlled automation

Every apply and destroy is a human-run step (D2). `scripts/plan.sh` never applies
(`scripts/plan.sh` header).

```sh
terraform -chdir=infra/terraform fmt -check -recursive -diff
scripts/check.sh --skip-sbt        # includes terraform validate of every root, backend disabled
scripts/plan.sh --list-order       # roots in dependency order
scripts/plan.sh --root base --plans-dir <private folder outside the repository> --var-file <private tfvars>
```

Every script prints its usage with `--help` (each script header, "Usage"): `scripts/check.sh`,
`package.sh`, `plan.sh`, `deploy.sh`, `smoke-test.sh`, `rollback.sh`, `run-bounded-pipeline.sh`,
`run-experiment.sh`, `archive-evidence.sh`, `cleanup.sh`, and the `emr-*.sh` helpers. The `--help`
output was not replayed by documentation-engineer (work orders D14-1 and DOC-F do not include running
these scripts).

| Step | Command (human or the named agent only) | Status |
|---|---|---|
| Plan | `scripts/plan.sh --root <root> --plans-dir <dir> --var-file <file>` | six roots planned in Phase 12 ([`phase-12/human-gate.md`](docs/agent-runs/phase-12/human-gate.md)); Phase 14: foundation, identity, data, network, neptune, identity re-plan and runtime planned, gated and applied by the human (H14-35..H14-41, H14-50, H14-55) |
| Package | `scripts/package.sh` | executed: exit 0 at about 20:39 CST on 2026-11-29 in the clean commit B clone (human-reported, H14-36) |
| Deploy | `scripts/deploy.sh --environment course --git-sha <sha> --desired-counts … --approval-ref <file> --runtime-plan-sha256 <sha256>` (deploy-engineer or the human) | executed three times by the human, **all failed**: exit 6 on an OCI-index scan (H14-55, H14-56); exit 6 on a pagination parsing defect (H14-57); wait-stable timeout after the scan gate passed, tasks exit code 2 (H14-58, H14-59). Release record: [`releases/2026-11-30-a51883b-phase14/release-record.md`](releases/2026-11-30-a51883b-phase14/release-record.md), status **FAILED / NOT RELEASED** |
| Smoke test | `scripts/smoke-test.sh --target aws --base-url <url> --environment course --git-sha <sha>` | not executed: the services never became stable (H14-58). Do not run with real credentials while R-P14-2 mi2 is open (H14-20) |
| Bounded EMR pipeline | `scripts/run-bounded-pipeline.sh --stage hadoop\|graph …` | Spark stage ran once in Phase 6 (e301), launched by the human's `emr-run` apply; the watch script was added in Phase 12 and has not been run live |
| Experiment | `scripts/run-experiment.sh --manifest <file>` (plan-only); `--execute --approval-file <ref>` | not executed; no manifest exists in `experiments/`; Phase 15 not executed (F17-8) |
| Evidence archive | `scripts/archive-evidence.sh --dest-root <folder> …` | executed in teardown batch 5: `evidence-20261130T074818Z-a51883b2acb3-p14-window`, 42 files, manifest sha256 `23302d13…3ff6`, redacted, kept private and not uploaded (H14-59) |
| Cleanup | `scripts/cleanup.sh` | list run executed; **FAILED at `foundation`** ("no Plan: line"); the human then applied gated destroy plans directly (H14-59..H14-61). See [Cleanup](#cleanup) |

The step-by-step sequence, with the defects found live and the manual workarounds used, is in
[`docs/runbook.md`](docs/runbook.md).

### Cloud route (human only) and its known defects

The cloud route is: plan and apply the Terraform roots in order, load DynamoDB and Neptune, ingest
embeddings, `activate` the graph run, apply `runtime`, deploy, smoke test, then tear down
([`docs/runbook.md`](docs/runbook.md)). Anyone repeating it must expect these recorded defects,
none of which is repaired at `a51883b`:

1. **Services exit with code 2 at startup** ("the configuration file cannot be read"; H14-59). Cause
   inferred, not verified; follow-up owner build-engineer (`docker/**`), with a container-start test.
2. **`deploy.sh` scan-status parsing:** with `--output text`, the paginated
   `describe-image-scan-findings` printed `COMPLETE` then `None`, which never equals `COMPLETE`
   (H14-57). Follow-up owner infra-engineer. Workaround used: a private PATH wrapper that adds
   `--no-paginate` to that one call only (H14-57, batch 11).
3. **OCI image index not scanned:** Docker buildx's default attestations push an image index that
   ECR basic scanning does not scan (H14-56). Workaround used: `BUILDX_NO_DEFAULT_ATTESTATIONS=1`.
4. **Titan throttling:** the on-demand Titan Embed V2 rate was exceeded at about 3.4 calls per second
   (HTTP 429, FAIL_FAST, H14-51). Workaround used: 6 small shards with a 75 s cooldown (H14-53).
5. **`cleanup.sh` fails on an outputs-only `foundation` state** (H14-59). Workaround used: gated
   direct destroy plans (a recorded deviation).

## API examples

The contract is [`modules/services/src/main/resources/openapi/scholarchain-v1.yaml`](modules/services/src/main/resources/openapi/scholarchain-v1.yaml)
(OpenAPI 3.0.3, owned by service-engineer). Summary and links: [`docs/api.md`](docs/api.md). Keys are
Bearer tokens with scopes `query`, `read` or `audit`. The examples below use placeholders and the
contract's own example question. No response is shown: no deployed service ever answered a query
(H14-58), and the only recorded responses are from the placeholder `local` run (route A above).

```sh
curl -s -X POST "$BASE_URL/v1/query" \
  -H "Authorization: Bearer <query-scope key>" -H "Content-Type: application/json" \
  -H "Idempotency-Key: <unique value>" \
  -d '{"question": "How many coauthors does Alice Archer have?", "mode": "synchronous"}'
curl -s "$BASE_URL/v1/queries/<queryId>/evidence" -H "Authorization: Bearer <read-scope key>"
curl -s "$BASE_URL/v1/explain/<queryId>"          -H "Authorization: Bearer <audit-scope key>"
```

Path IDs must be percent-encoded (`/` as `%2F`), per the contract's `info.description`.

## Cleanup

Human only; no agent runs `scripts/cleanup.sh` (the script refuses agent-like environments and the
guard blocks it; `scripts/cleanup.sh` header lines 7-16). It lists before it deletes:

```sh
scripts/cleanup.sh --i-am-the-human --environment course --plans-dir <new private folder> --var-file <private tfvars>
scripts/cleanup.sh --i-am-the-human --environment course --plans-dir <same folder> --confirm-plan-checksum <CLEANUP-PLAN-SHA256>
```

Order, prerequisites (empty the ECR repository and the base bucket first) and the read-only checks
afterwards: [`infra/terraform/README.md`](infra/terraform/README.md) §14.10 and
[`docs/runbook.md`](docs/runbook.md) §5.

**What actually happened in the Phase 14 teardown** (D20,
[`cleanup-evidence.md`](docs/agent-runs/phase-14/cleanup-evidence.md); H14-59..H14-62):

- The `cleanup.sh` list run **failed** at `foundation` ("no Plan: line"), so no scripted delete run
  was possible. The human applied the saved and fresh destroy plans directly, each gated (delete-only,
  approved count, us-east-2, checksum re-checked). This is a recorded deviation from the scripted route.
- The Neptune destroy was **interrupted by ExpiredToken** (H14-60) and resumed in batch 13.
- Destroyed: runtime 21, neptune 3 + 5, identity 19, data 16, network 60 (H14-60, H14-61).
- Timing: batch 5 started at 01:46 CST, before the 02:15 CST hard start; the destroys ran after
  02:15 because of the ExpiredToken interruption; cleanup was verified by the final inventory at
  **03:03 CST**, within the 03:15 CST verified-cleanup target (H14-53, H14-59, H14-62).
- Inventory after, direct checks: no Neptune cluster, 0 interface endpoints, 0 ACTIVE ECS clusters,
  0 DynamoDB tables, 0 vector buckets, 0 HTTP APIs, 0 NAT gateways, 0 load balancers.
- **Retained:** the `base` root (VPC, internet gateway, route table, subnet, default security
  groups, and the e301 EMR run bucket with the graph output). Base retained: scope proposed as G-F8
  in H14-49, not ratified before the teardown; outcome and scope ratified retrospectively by the
  human on 2026-11-30 at 14:18 CST (F17-15 in
  [`phase-17/decision-register.md`](docs/agent-runs/phase-17/decision-register.md)). The human
  executed every teardown batch. The remaining tag-listing rows
  are inferred to be lagging listings of deleted resources, not verified.
- Cost: **provisional.** Cost Explorer showed `-0.0000000001 USD` month to date at 03:03, which lags;
  the orchestrator's estimate is about USD 6-7, not a billed figure.

Incident records (incident-responder, F17-12): [`docs/incidents/README.md`](docs/incidents/README.md),
[`INC-2026-11-30-01-ecs-deploy-config-read-failure.md`](docs/incidents/INC-2026-11-30-01-ecs-deploy-config-read-failure.md)
and
[`INC-2026-11-30-02-credential-exposure-and-handling.md`](docs/incidents/INC-2026-11-30-02-credential-exposure-and-handling.md).

## Known limitations

Sources: [`submission-checklist.md`](docs/agent-runs/phase-14/submission-checklist.md) §D,
[`closure.md`](docs/agent-runs/phase-14/closure.md), `docs/agent-runs/phase-14/reviews/` and
`verification/`.

1. **Minimum acceptance criteria** (assignment :2840-2858), final status:
   - **5 (graph loaded into Neptune): met.** 255,699 records LOADED (H14-50).
   - **6 (operational state in DynamoDB): met.** 5,483 records loaded (H14-43); graph run e301 ACTIVE
     in the registry (H14-54).
   - **7 (embeddings stored and queried in S3 Vectors): stored, never queried by the application.**
     432 vectors written and verified by `ingest --verify` (H14-54); no runtime query ever read them.
   - **8 (runtime services execute a graph plus vector RAG workflow): not met.** The deployed tasks
     exited with code 2 (H14-59). The workflow ran only locally on placeholder data (route A).
   - **9 (LLM returns evidence-backed claims): partly.** Phase 5 live adjudication returned 11 of 17
     valid items; live answer synthesis was never run.
   - **11 (automation): partly.** Package, deploy, archive and the cleanup list run were executed, with
     the defects listed under [Cloud route](#cloud-route-human-only-and-its-known-defects); smoke test
     and experiments were not executed.
   - **12 (elasticity instrumented and demonstrated): not met.** Phase 15 was not executed (F17-8).

   The assignment states the core grade is zero when the central application is absent or
   nonfunctional (assignment :2842).
2. **ER v2 is not done.** The first `er-cluster-v2` run failed with 426 F9 decision-reference errors;
   the repair was never started (ER14-1; H14-21). The graph loaded into Neptune and activated in
   Phase 14 is the historical ER v1 graph e301, labelled as such (H14-7, H14-54).
3. **R-P14-3a F1, marker-relevance gap (major, process).** The §8.1 relevance rules exclude
   `infra/**`, `scripts/**` and Markdown, but tests read some of those files, so a "current" test
   marker can coexist with a failing `sbt check`. Not repaired; it needs factory-engineer and
   build-engineer with ratification ([`R-P14-3a.md`](docs/agent-runs/phase-14/reviews/R-P14-3a.md)).
   Mitigation: the orchestrator's own full check (§8.2).
4. **Dead configuration key `bedrock.max-tokens`.** `application.aws.conf:91` sets
   `max-tokens = 1024`, but ModelSynthesizer does not read it; the effective bound is
   `budgets.max-output-tokens` (R-P14-3b MA1, closed by Sv14-2; the key is kept with a comment; rag-engineer
   follow-up open, [`R-P14-3c.md`](docs/agent-runs/phase-14/reviews/R-P14-3c.md)).
5. **Open review findings accepted for this scope:** R-P14-2 mi1-mi4 and nt1-nt4, R-P14-1 m5
   (H14-19, H14-20); R-P14-3c m1-r, m2, n1, n3, n4. **mi2:** `scripts/smoke-test.sh` still has
   line-based `--base-url` checks, so it must not be run with real credentials until repaired (H14-20).
6. **Ranking-question limits** L9-4..L9-7 of the runtime planner
   ([`phase-09/acceptance-gate.md`](docs/agent-runs/phase-09/acceptance-gate.md) §5). The L9-7 ruling
   for live synthesis with the grammar planner supersedes `phase-09/acceptance-gate.md`:147-148 (H14-27).
7. **The services do not check Neptune's ACTIVE run**, so `activate` must be given
   `--neptune-cluster-id` (St14-3, [`closure.md`](docs/agent-runs/phase-14/closure.md)).
8. **Evidence gaps:** `prompt.md` missing for phases 06 and 09-13; final `human-gate.md` missing for
   04, 05 and 09 ([`evidence-index.md`](docs/agent-runs/evidence-index.md)). `commit.txt` for phases
   01, 03, 04, 05, 06, 09 and 14 was backfilled in Phase 17 by the orchestrator, read-only from
   `git log` (F17-11), not written at the time of those phases.
   T14-1 and T14-2 handed back no report.
9. **Deadline:** the assignment says Wednesday 2026-11-25, 11 PM CST (assignment :3006). The working
   deadline in the Phase 14 records is Monday 2026-11-30, 20:00 CST, "subject to verification of the
   instructor's announcement" (H14-22). Unverified in the repository.
10. Hadoop MapReduce ran in local bounded mode only; the EMR Hadoop stage exists in `emr-run` but no
    EMR Hadoop run is recorded. The graph bucket holds 984 objects, one more than the historical 983;
    the extra one is the zero-byte `output/graph/_work/` folder marker, and this is not a per-object
    checksum verification (H14-32).
11. No tfsec or checkov scan: neither is installed; the security checklist is manual
    ([`infra/terraform/README.md`](infra/terraform/README.md) §7, §13.8).
12. **Credential incidents during the live window** (details in
    [`docs/threat-model.md`](docs/threat-model.md) §5):
    - a temporary session token was pasted by the human into an external chat service (H14-51);
    - the orchestrator printed one session token into its own session output (H14-50);
    - the orchestrator ran one read-only AWS call itself, against rule H14-13 (H14-45);
    - raw DEBUG logs that contain expired session tokens are kept private and were never archived
      unsanitised (H14-46, `cleanup-evidence.md`).

    Formal revocation of the exposed session was not done; its role was destroyed at teardown
    (H14-53, H14-61). Incident record:
    [`INC-2026-11-30-02-credential-exposure-and-handling.md`](docs/incidents/INC-2026-11-30-02-credential-exposure-and-handling.md)
    (index: [`docs/incidents/README.md`](docs/incidents/README.md)).
13. **Teardown timing:** batch 5 started at 01:46 CST, before the 02:15 CST hard start; the destroys
    ran after 02:15 because of the ExpiredToken interruption (H14-60); cleanup was verified at
    03:03 CST, within the 03:15 CST target (H14-53, H14-59, H14-62). The cost is provisional (about
    USD 6-7 estimated).

## Deliverable index D01-D20

Statuses **COMPLETE**, **PARTIAL** and **INCOMPLETE** are the independent F17-A audit's
(code-reviewer, read-only; summarised in F17-5 of
[`phase-17/decision-register.md`](docs/agent-runs/phase-17/decision-register.md)). They are not this
author's own rating. Requirement text: assignment :2763-2784.

| ID | Deliverable | F17-A status | Evidence |
|---|---|---|---|
| D01 | Private Git repository | PARTIAL | History `git log` (Phases 0-14); final tag `v1.0-final` (human, on the submission commit); repository public on the professor's instruction and URL submitted through Teams (human statement, F17-30; not evidenced in the repository) |
| D02 | Agentic constitution | COMPLETE | `CLAUDE.md`, [`docs/agents.md`](docs/agents.md), `.claude/agents/` (18), `.claude/hooks/` (5), `.claude/commands/` (5), `.claude/settings.json`, `.mcp.json`; tool-version record is Phase 1 only ([`tool-versions.md`](docs/agent-runs/phase-01/tool-versions.md)) |
| D03 | Agent run evidence | PARTIAL | [`docs/agent-runs/`](docs/agent-runs/README.md); gaps in [`evidence-index.md`](docs/agent-runs/evidence-index.md) |
| D04 | Deterministic build | COMPLETE | `build.sbt`, `project/`, `.scalafmt.conf`; [`full-check-4.md`](docs/agent-runs/phase-14/verification/full-check-4.md) EXIT=0; fresh-clone `sbt -batch clean check` of `a51883b` exit 0, 4,585 tests, 0 failed ([`fresh-clone-check.md`](docs/agent-runs/phase-17/verification/fresh-clone-check.md)) |
| D05 | Dataset package | COMPLETE | [`datasets/dataset-manifest.yaml`](datasets/dataset-manifest.yaml), `datasets/schemas/`, `samples/`, `evidence/`, `scripts/` |
| D06 | Hadoop package | COMPLETE | `modules/hadoop`, [`HADOOP.md`](modules/hadoop/HADOOP.md), [`phase-04-acceptance-evidence.md`](docs/agent-runs/phase-04/phase-04-acceptance-evidence.md); local bounded runs only, no EMR Hadoop run |
| D07 | Entity-resolution package | COMPLETE | [`phase-05-gate-record-DRAFT.md`](docs/agent-runs/phase-05/phase-05-gate-record-DRAFT.md) (offline accepted), live LLM PARTIAL 11 of 17; ER v2 not delivered (ER14-1) |
| D08 | Spark package | COMPLETE | `modules/spark`, [`emr-run-report-e301.md`](docs/agent-runs/phase-06/emr-run-report-e301.md) |
| D09 | Storage package | PARTIAL | adapters and loaders accepted locally ([`phase-07/human-gate.md`](docs/agent-runs/phase-07/human-gate.md), [`phase-08/human-gate.md`](docs/agent-runs/phase-08/human-gate.md)); live: DynamoDB 5,483 records (H14-43), Neptune 255,699 records (H14-50), 432 vectors (H14-54); entity-link load result unknown (H14-50); AWS ITs not run; no OpenSearch |
| D10 | Runtime collaboration-analysis package | PARTIAL | [`phase-09/acceptance-gate.md`](docs/agent-runs/phase-09/acceptance-gate.md) (offline); local placeholder run (H14-63); live synthesis never run |
| D11 | Microservices package | PARTIAL | `modules/services`, OpenAPI contract, [`phase-10/human-gate.md`](docs/agent-runs/phase-10/human-gate.md) (local); deployed tasks exited with code 2 (H14-59) |
| D12 | Terraform package | PARTIAL | 13 roots; six Phase 12 plans ([`phase-12/human-gate.md`](docs/agent-runs/phase-12/human-gate.md)); Phase 14 plans reviewed and applied (H14-35..H14-41, H14-50, H14-55); no automated security-scan results |
| D13 | Reproducibility automation package | PARTIAL | `scripts/`; package, deploy, archive and the cleanup list run executed, with defects (see [Cloud route](#cloud-route-human-only-and-its-known-defects)); smoke test, experiment and rollback never executed; no CI workflow (`.github/` absent) |
| D14 | Deployment package | INCOMPLETE | [`release-record.md`](releases/2026-11-30-a51883b-phase14/release-record.md) (deploy-engineer, F17-13): **FAILED / NOT RELEASED**, smoke tests not run, rollback not performed; image digest `sha256:5c3f820d…c53a` and the failed deploy are in the register (H14-57..H14-59) |
| D15 | Experiment package | INCOMPLETE | `experiments/` and `load-tests/` hold only `.gitkeep`; Phase 15 not executed (F17-8) |
| D16 | Evaluation package | PARTIAL | [`docs/evaluation.md`](docs/evaluation.md): offline evaluations and the Phase 14 live data-plane results; no performance, live answer or elasticity evaluation |
| D17 | Documentation package | PARTIAL | this README and the files in the [documentation map](#documentation-map) |
| D18 | Final report | PARTIAL | [`reports/final-report.md`](reports/final-report.md) (25 sections) |
| D19 | Demonstration video | INCOMPLETE at F17-A; video recorded afterwards (not re-audited) | [narrated video](https://youtu.be/rnr-Bo1Cr6Y) (6 min 32 s, Unlisted; human-confirmed playable, F17-31); script [`docs/demo-script.md`](docs/demo-script.md); shows local and archived evidence only — no live deployment existed to show |
| D20 | Cleanup evidence | PARTIAL | [`cleanup-evidence.md`](docs/agent-runs/phase-14/cleanup-evidence.md): inventory before (01:46) and after (03:03), retained `base` explained, cost provisional; [`docs/runbook.md`](docs/runbook.md) §5 |

The F17-A statuses were set at about 13:55 CST on 2026-11-30, before this documentation revision and
before `cleanup-evidence.md` was recorded (F17-5, F17-6). The final independent review R-P17-F
returned REQUEST-CHANGES; documentation repairs (work order DOC-R) followed, and the outcome is
recorded in [`phase-17/decision-register.md`](docs/agent-runs/phase-17/decision-register.md).

## Documentation map

| Document | Content |
|---|---|
| [`docs/assignment.md`](docs/assignment.md) | the unchanged assignment text |
| [`docs/architecture.md`](docs/architecture.md) | build-time and runtime diagrams, technology rationale |
| [`docs/data-lineage.md`](docs/data-lineage.md) | datasets to stores, with run IDs |
| [`docs/threat-model.md`](docs/threat-model.md) | assets, threats, controls, residual risks |
| [`docs/service-limits.md`](docs/service-limits.md) | bounds, quotas and caps |
| [`docs/runbook.md`](docs/runbook.md) | deployment and teardown sequence, known defects and the workarounds used |
| [`docs/evaluation.md`](docs/evaluation.md) | consolidated evaluation evidence |
| [`docs/demo-script.md`](docs/demo-script.md) | demonstration script for a recording with the environment destroyed |
| [`cleanup-evidence.md`](docs/agent-runs/phase-14/cleanup-evidence.md) | D20: inventory before and after, retained state, provisional cost (human-owned record) |
| [`local-e2e-validation.md`](docs/agent-runs/phase-14/local-e2e-validation.md) | the local placeholder run and the real-data dry run (human-owned record) |
| [`docs/incidents/README.md`](docs/incidents/README.md) | incident records INC-2026-11-30-01 (ECS deploy configuration read failure) and INC-2026-11-30-02 (credential exposure) (incident-responder, F17-12) |
| [`release-record.md`](releases/2026-11-30-a51883b-phase14/release-record.md) | Phase 14 release record: FAILED / NOT RELEASED (deploy-engineer, F17-13) |
| [`docs/api.md`](docs/api.md) | API reference pointer to the OpenAPI contract |
| [`reports/final-report.md`](reports/final-report.md) | final report |
| [`docs/agents.md`](docs/agents.md) | ownership, routing, gates (factory-engineer) |
| [`docs/agent-runs/`](docs/agent-runs/README.md) | phase evidence (human-owned) |
