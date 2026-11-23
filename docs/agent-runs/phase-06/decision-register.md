# Phase 6 decision register

Assembled by the orchestrator. Human decisions are quoted or summarized from the human's work order of 2026-11-21 ("Phase 6 Overnight Execution"). The full background is in the readiness assessment and the clarifications given in the session on 2026-11-21.

## Human decisions (2026-11-21)

- **G6-0. Authorization.** Phase 6 implementation is authorized locally.
  - **Allowed:** local file changes for Phase 6 through the owning agents; local Hadoop regeneration from committed datasets; backups under `<private-backup>/`; local Scala, Hadoop, Spark and sbt tests; code reviews and repairs; documentation; read-only AWS EMR release-metadata checks.
  - **Not allowed:** paid AWS resources, EMR job submission, Terraform apply, uploads to AWS, Bedrock calls, commits or pushes, changes to unrelated phases, changing approved contracts without stopping for human approval, declaring Phase 6 accepted unless every gate item has passed.
- **DP-4 (approved):**
  - **D4-1:** read Phase 5's canonical researchers, authorships and resolved works; never cluster identities again.
  - **D4-2:** keep the derived entity-resolution layout; add a versioned core path renderer.
  - **D4-3:** accept every valid non-hidden `*.jsonl.gz` file; no particular part-file name is required.
  - **D4-4:** a run-level `_RUN_COMPLETE.json` with file hashes, sizes, record counts, run IDs and policy versions. Keep h1 unchanged; produce a new run h3 with the marker and verify that its substantive records match h1. If that cannot be done safely, stop and report.
  - **D4-5:** explicit Hadoop and entity-resolution roots and run IDs; never the latest run.
  - **D4-6:** promote the resolved-work record into core without changing its meaning.
  - **D4-7:** keep unresolved author mentions, singleton researchers and identity uncertainty.
- **DP-6 (approved):**
  - **D6-1:** versioned graph output contracts in core: canonical node and edge records, component and community membership, researcher metrics (`ResearcherMetrics` schema version 2, under the repository's schema-evolution rules), bridge metrics with definitions, k-core, path evidence, temporal changes, semantic summaries, integrity violations, and load manifests for Neptune, DynamoDB, S3 Vectors and S3. A Neptune-compatible CSV export is produced as well as Parquet.
  - **Stable IDs `pe1:` and `ss1:`:** document exact deterministic formulas and have them reviewed independently before downstream outputs depend on them. Do not change existing formulas.
  - **D6-2:** the proposed definitions of P_r, C_r, T_r, A_r, M_r and W_r, kept separate, with the works responsible for M_r recorded. The inequality `W_r - ambiguousCoauthorLinks <= T_r` is a counted diagnostic, not a run-failing invariant.
  - **D6-3 (duplicated author slots):** keep Phase 5's identities; never merge or delete researchers automatically; keep the coauthor edges derived from Hadoop pairs; flag possible identity-related inflation; record the ambiguity and integrity evidence.
  - **CONTRACTS.md §4.4 approved:** undated works are excluded from dated windows, and their counts are reported.
  - **D6-4 (windows, inclusive years):** comparison windows `w1985-2015`, `w2016-2020`, `w2021-2026`. The outer bounds come from the input data and are recorded in the run manifest. Also a full-period headline window, with support for the optional since-2015 query window. Community IDs are never compared directly across windows; documented membership-overlap comparisons are used instead.
  - **Algorithms:** distributed DataFrame-native, unless the smoke test shows a compelling need for something else. Connected components by a distributed iterative method; paths by bounded distributed breadth-first search; communities by documented label propagation; bridges by cross-community degree, directly connected community count and participation coefficient; distributed coreness; explicit window comparisons; deterministic evidence-backed summary templates. Approximate betweenness is not required.
  - **Job 5:** the proposed bounded benchmark-pair strategy (self-pairs, disconnected pairs, unknown IDs). Never collect the full graph to the driver.
- **EMR:** only read-only release-metadata checks are allowed. The bounded EMR run stays outstanding until the human approves paid execution separately.
- **Commits:** none by agents. No Claude co-author trailer in any proposed commit (H26 carried over).

## Human decisions, round 2 (2026-11-21, answered in session)

- **DR6-1: Option A approved.**
  - A new additive core record `TemporalMembershipChange` (CONTRACTS.md §5.15) with a new `GraphEnums` measure enum: `COMPONENT_SIZE`, `COMMUNITY_SIZE`, `COMMUNITY_MEMBERSHIP_JACCARD`, `COMMUNITIES_CONNECTED`.
  - `TemporalChange` and the Phase 3 `CollaborationMetric` stay unchanged.
- **Stable-ID sign-off:** the human signs off the `pe1:` and `ss1:` formulas as approved by review R-C1C2-2.
- **D6-4 windows:** the pinned D6-4 cuts satisfy README :1278 ("configurable year windows") for Phase 6.
- **Neptune scope:** AuthorMention vertices and RESOLVES_TO edges stay in Parquet only. The Neptune export scope is decided in Phase 7.
- **O17 accepted:** `validateRoot` rejects encoded dot segments and `%2F`/`%5C` only, as documented.
- **EMR preparation authorized (authoring only):**
  - infra-engineer may write the Terraform, IAM, S3, submit and teardown artifacts; experiment-engineer may write the run manifest.
  - Nothing beyond local checks: no `terraform plan` or `apply`, no upload, no cluster, no job, no spend.
  - Paid execution still needs a separate explicit approval.
- **EMR path, from I1 (`report-I1-infra-engineer.md`):**
  - **Runtime:** EMR on EC2 release `emr-spark-8.2.0` (Spark 4.1.3, Scala 2.13.17, Hadoop 3.4.2, Java 17) in us-east-2. The build pins move from Spark 4.2.1 / Hadoop 3.5.0 to **Spark 4.1.3 / Hadoop 3.4.2**: a version-value change by dependency-updater, approved as a minor downgrade.
  - **Cluster:** fix F1 (SparkSessions forces a loopback driver and the builder master; spark-engineer), then 1 primary + 1 core m5.xlarge on YARN.
  - **Terraform:** two roots.
    - `infra/terraform/base`: S3, IAM, network and security groups.
    - `infra/terraform/emr-run`: one self-terminating `aws_emr_cluster` with the step inline.
    - The human's apply of `emr-run` is the launch, and the human runs destroy afterwards. Agents never plan, apply or destroy.
  - **Limits:** a **$3 cost cap** for the bounded EMR run including retries, a 45-minute maximum step time, and a 15-minute idle auto-termination.
  - Still needed before execution: the human's approval of the plan, the upload of the inputs and the jar, and the run itself.

## Human decisions, round 3 (2026-11-22, user message in session)

- **Phase 6 implementation approved** (the human's words: "Phase 6 implementation is approved"). The Phase 6 gate itself still waits for the bounded EMR run.
- **Read-only plan of `infra/terraform/base` authorized**, as a narrow amendment of round 2 ("no `terraform plan`", "Agents never plan"). The amendment covers `base` only:
  - infra-engineer may run `terraform validate` and `terraform plan` (never apply or destroy). The plan files go to the session scratchpad, not the repository.
  - The plan uses the human's existing local credentials and makes read-only AWS API calls. It creates no resource and costs nothing.
  - Still not authorized: any apply, upload, `emr-run` plan, cluster, job, spend, commit or push. The rerun of the full `sbt check` is waived for this step, because no file relevant under §8.1 changes.
- **Rule check (orchestrator, before dispatch):**
  - matrix v1 and `docs/agents.md` §3 list "plan" as an infra-engineer gate activity;
  - the guard blocks only apply, destroy, `-auto-approve` and state mutation;
  - P7 (lock writes against remote state) does not apply to the local backend;
  - no allow rule matches `terraform plan`, so the human sees a permission prompt.

- **R-P1 disposition: option A** (user message 2026-11-22).
  - infra-engineer fixes F1 (the lifecycle filter, MAJOR) and F2 (the S3 permission for the event-log directory, MINOR), with the simplest safe corrections.
  - Findings F3 to F7 are handled through documentation or read-only checks.
  - The work then reruns only fmt, validate and the read-only plan of `base`, followed by a focused re-review.
  - Still not authorized: `sbt check`, a repeat of the completed audits, any apply, upload, launch, spend, commit or push.
- **Orchestrator choices for "simplest safe" (O26):**
  - **F1:** remove the `expire-spark-events` lifecycle rule. That removes any path by which the marker could expire. Event logs cost cents, and the bucket is emptied at the end of the phase (README §6.2).
  - **F2:** add the exact key `spark-events_$folder$` to `HeadBareDirectoryKeys`. The change stays inside `base`, and `emr-run` is unchanged.

## Human decisions, round 4 (2026-11-22, user message "final Phase 6 completion workflow")

- **Permanent Git and authorship policy (all phases, all agents):**
  - The human is the sole Git commit author.
  - Claude and every agent are forbidden from running `git commit`, `git push`, `git tag`, or any history rewrite (rebase, amend, reset of commits, filter-branch, and similar).
  - No `Co-Authored-By`, `Co-authored-by` or other AI attribution trailer appears in any commit message.
  - Git is never configured with Claude or an agent as the author.
  - Agents may run read-only Git commands and may draft a suggested commit message with no trailers.
  - This policy overrides any default commit-attribution guidance.
  - Recording it in `CLAUDE.md` is a constitutional change: factory-engineer prepares it (work order F-GIT-1), and it takes effect after the human ratifies it and restarts the session. Until then, this register entry governs.
- **Base deployment (human, reported in session):**
  - The human applied the reviewed `base` plan (`9cb89828…94a5`): 26 added, 0 changed, 0 destroyed, in the Building Things account (ID redacted), us-east-2.
  - Bucket `scholarchain-emr-run-5d293c4dd02bdbc760ec3dea19`.
  - The lifecycle check passed: exactly two rules.
  - The IAM check passed: four HeadBareDirectoryKeys resources, including `spark-events_$folder$`.
  - No EMR cluster was launched.
- **Authorized now:**
  - the final jar rebuild (`sbt sparkAnalytics/assembly`, not the full check);
  - the read-only EMR preflight;
  - after the run, all permitted verification, output validation, reviews and documentation.
- **`emr-run` plan: authorized.** The human's instruction 4 says "Prepare and independently review the emr-run Terraform plan", and makes it conditional only on the guard rules. The guard blocks only apply, destroy, `-auto-approve` and state mutation, not plan. So this round explicitly amends round 2 ("Agents never plan") for a read-only plan of `emr-run`, as round 3 did for `base`.
  - infra-engineer may write the per-run `run.auto.tfvars` (gitignored) and run init, validate and plan. The plan files go to the scratchpad.
  - Not authorized for agents: any apply, destroy, upload or launch.
- **Spending target:** about $3 total for the bounded EMR run, including retries. This is not an AWS-enforced cap; the guardrails are the step timeout, the idle auto-termination, TERMINATE_CLUSTER, and the human's destroy.
- **Phase 7 must not begin.**

## Orchestrator interpretations (routine; the human may override)

- **O1:** the stage order is P6-0, then C1/C2, contract review, E1, S0, the Stage 1 gate, then S1 to S5, with a review after each. Only one editing agent runs at a time (`docs/agents.md` §8.3).
- **O2:** the orchestrator makes the input backups itself with `cp -Rp` (not specialist work): `<private-backup>/p6-inputs-backup/`.
