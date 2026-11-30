# Phase 14 decision register

| ID | Date | Decision |
|---|---|---|
| H14-1 | 2026-11-28 | **G2(a) APPROVED:** the local data lane. entity-resolution-engineer (ER v2 regeneration and comparison with h3), then spark-engineer (graph rebuild and output validation), then an independent code-reviewer. Local only. Existing Hadoop inputs. Historical h3 evidence is read-only. Generated data stays outside the repository. No paid model calls, no AWS. Actual evidence is preserved and failures are reported accurately. |
| H14-2 | 2026-11-28 | **G2(b) PENDING** until AWS authentication is verified. The previously used role was `AccountFullAccessRole`, which is not a verified read-only role. No read-only profile is assumed to exist. Region us-east-2. |
| H14-3 | 2026-11-28 | The reduced deployment scope (execution-plan.md) is accepted **for planning only**. It is not final acceptance of the professor's requirements. A path to live semantic retrieval, model synthesis and elasticity experiments is preserved within the remaining budget. |
| H14-4 | 2026-11-28 | The clean-checkout deployment requirements are preserved: package.sh and deploy.sh refuse a dirty tree, and deploy.sh also refuses a `--git-sha` that is not HEAD. The two earlier Phase 14 documents, human-reported-prerequisites.md and execution-plan.md, are kept and are taken into account. |
| H14-5 | 2026-11-28 | **ER policy repair.** Keep both the cannot-link safety rule and the F9 own-sides invariant. Prefer explicit cluster-level provenance for cross-member cannot-link causes over weakening F9 globally. entity-resolution-engineer finds the smallest compatible repair from the existing contracts. The `er-cluster-v2` label stays only if the versioning contracts justify it. Regression tests cover cross-member cannot-link conflicts, valid provenance, invalid references and fail-closed behaviour. |
| H14-6 | 2026-11-28 | **Repair authorised:** the entity-resolution-engineer repair, focused regression tests, an independent review, full validation, then the ER v2 regeneration. The ER14-1 failure evidence and all h3 evidence are preserved. No fabricated results. **Before any source change, an isolated repair workspace is proposed** that keeps the deployment commit, image tags, plan checksums and validation evidence consistent. Any Git worktree, branch, commit or other Git mutation is a separate human action. |
| H14-7 | 2026-11-28 | **Conditional, narrow exception to G11-9:** the existing Phase 6 graph may be loaded as explicitly labelled *historical ER v1 sample data* for the initial Phase 14 demonstration only. This authorises no new graph processing from obsolete ER output. Before use, the actual artifacts are located, and their checksums, provenance and compatibility with the current loader are verified. They are never relabelled as v2. The repaired v2 graph remains required for the current-data evaluation. |
| H14-8 | 2026-11-28 | **Deployment integrity:** `.git/info/exclude` is not modified, and Phase 14 documents are not hidden (option A in execution-plan.md is **rejected**). A reproducible, independently reviewable solution to the approval-file and commit-SHA conflict is required. Deployment and repair artifacts are kept separate. No full-access AWS credentials go to agents without separate explicit approval. |
| H14-9 | 2026-11-28 | **St14-2 APPROVED:** the storage-engineer graph activation CLI plus the local real-Parquet check on the verified Phase 6 artifacts. Fail closed; explicit run confirmation; existing registry invariants and authentication kept; no incomplete or invalid run can become ACTIVE; positive and negative regression tests; no AWS activation and no AWS calls. |
| H14-10 | 2026-11-28 | **IN14-1 APPROVED:** the infra-engineer repair of the approval-file and commit-SHA conflict. Clean-tree enforcement, exact commit binding, plan-checksum verification and explicit human approval are kept, and no safeguard is weakened or bypassed. Regression tests cover missing, invalid, mismatched and valid approval records. The repaired, reviewed commit X′ becomes the proposed deployment commit. |
| H14-11 | 2026-11-28 | **Validation:** focused tests after each repair; **one** full `sbt -batch check` covering both repairs, with an independent code review; no duplicate full runs; actual results preserved; unresolved findings disclosed. |
| H14-12 | 2026-11-28 | **Workspace layout approved in principle:** a separate deployment clone, with repairs in `~/ScholarChain`. The human does every Git mutation. The deployment commit is immutable once approved. Every plan and deployment record is bound to the correct commit. No state is copied or migrated. Untracked documentation is not hidden and clean-tree checks are not weakened. |
| H14-13 | 2026-11-28 | **AWS execution ownership approved in principle:** the human runs every approved AWS command, plan, apply, deployment and smoke test. Agents prepare commands and independently review the redacted evidence. The arrangement is disclosed accurately against the professor's deploy-engineer work order. No agent receives full-access AWS credentials. G2(b) remains pending authentication verification. |
| H14-15 | 2026-11-29 | **Deployment safety repair APPROVED (infra-engineer):** fix M1 with strict whole-string validation of plan checksums, Git SHAs and approval paths. Embedded newlines and malformed values are refused. Approval-file verification and hashing are made consistent (m2). Every existing deployment safeguard and regression test is kept. The tracked-clean residual risk is documented (m3). |
| H14-16 | 2026-11-29 | **T14-1 continuation APPROVED (test-engineer), bounded:** focused regression tests run after the infra repair. The two tests that exposed M1 are kept. A complete §7 report is returned, with actual counts, commands, results and guard incidents. Assertions are not weakened to make tests pass. This is the human approval required by §8.3(3) after the T14-1 overrun. |
| H14-17 | 2026-11-29 | **Storage documentation APPROVED (storage-engineer):** documentation findings only (m1, m4, n2). The validated activation implementation is kept. |
| H14-18 | 2026-11-29 | **Validation:** single-editor ownership; one full `sbt -batch check` after the repairs, avoiding overlapping full runs; an independent re-review; no disabled hooks, marker changes, suppressed failures or bypassed validation. The full-check-1 failure evidence and the isolated T10 rerun are kept. The T10 failures are **not** called conclusively load-induced unless the full check passes. |
| H14-19 | 2026-11-29 | **Scheduling (about 08:21 CST Sunday):** about 35 h 39 min remain before the Monday 20:00 CST deadline. Shortest viable path to a working deployment, meaningful evaluation, demonstration and submission. The human has limited availability on Sunday. **W4 does not open until the human explicitly confirms availability to supervise deployment through verified cleanup.** m5 (gated-suite assertions) was not approved for repair in this round, so it stays an open, disclosed finding. |
| H14-20 | 2026-11-29 | **Local repair acceptance.** Human verification: `/usr/local/bin/bash -n scripts/deploy.sh` in `~/ScholarChain`, EXIT=0, which satisfies R-P14-2 condition (b). Full check 2 and R-P14-2 are accepted. The remaining minor findings mi1-mi4 and nits nt1-nt4 are accepted for the current local submission scope, with explicit disclosure. **The live smoke-test script must not be used with real credentials** while the `--base-url` validation finding (mi2) is open. The missing test-engineer hand-backs (T14-1, T14-2) and every guard incident are preserved accurately. No further implementation or repair round. |
| H14-21 | 2026-11-29 | **Submission scope.** The human has reached the Sunday afternoon development cutoff and intends to submit today. **W4 stays closed; no further live AWS deployment is authorised.** Phase 14 closes as **locally validated but incomplete against the professor's deployment gate.** Explicitly disclosed as outstanding: the ER v2 regeneration (ER14-1 failure, repair not started), live deployment and smoke tests, live semantic retrieval and model synthesis, elasticity, and every other unverified function. The next step is final submission preparation (existing Phase 15/16 evidence, Phase 17 deliverables first). |
| H14-22 | 2026-11-29 | **Revised decision: resume Phase 14 deployment preparation.** Having reviewed the minimum acceptance criteria and the core-grade risk, the human will attempt a bounded live AWS deployment before submission. **Supersedes H14-21's abandonment of live deployment**; H14-21 is kept as historical evidence. The goal is the shortest viable path to an evidence-backed collaboration query through deployed services, Neptune, DynamoDB and S3 Vectors. Full check 2, R-P14-2 and the human syntax check are kept. The mi2 minimum repair, the RAG prerequisites (ER v2, embedding ingest) and a bounded sequence with stop conditions are to be prepared. $25 cumulative budget. **Preparation only:** no AWS, paid model, Git, apply or destroy, or billable action; W4 stays closed until the human explicitly approves the window and confirms supervision through verified cleanup. The deadline is Monday 2026-11-30 20:00 CST, **subject to verification of the instructor's announcement**. |
| H14-23 | 2026-11-29 | **Scheduling:** submission is tonight (Sunday); Monday is not a working day. Deployment, demonstration evidence and verified cleanup must be done by **19:00 CST at the latest**; the evening is for documentation, evaluation consolidation, autograder checks, video, final validation and submission. Minimum viable end-to-end only; no optional or unrelated repairs. Explicit time-based stop conditions; report blockers promptly. Safe cleanup, safeguards and evidence integrity are not traded for schedule. |
| H14-24 | 2026-11-29 | (1) **APPROVED:** IN14-3, T14-3, full check 3 and a parallel independent re-review; all safeguards and regression tests kept. (2) **APPROVED:** bounded **read-only** AWS identity, spend and historical-bucket checks, executed by the human; no credentials or account identifiers in committed evidence. (3) Titan embedding ingest approved **in principle**, max $0.50, subject to verified headroom and explicit W4 approval. (4) **Offline-only synthesis not final:** live LLM synthesis is central; assess whether the service-engineer change fits the repair and validation window without delaying deployment. Also assess a minimal measured scale-out and scale-in. Stop conditions S1-S7 accepted, with teardown starting **no later than 18:15 CST**; safe cleanup takes precedence. $25 cumulative; the $5.75 estimate is not spending authority. W4 stays closed. |
| H14-25 | 2026-11-29 | **Revised schedule and deployment decision.** The development window is extended to about **23:00 CST**, with verified cleanup by **midnight**; submission preparation runs overnight; Monday daytime is unavailable. **Option P is not selected yet; option F's feasibility is investigated first.** An expedited read-only assessment covers: reuse of existing ECS task definitions or infrastructure; a bounded one-off ECS loader task in the VPC; a temporary EC2 loader with secure access; SSM port forwarding. It gives the minimum code, Terraform, IAM, network and authentication changes for each, and checks whether the 2.5-3 h estimate is real. It also covers the minimum changes for live semantic retrieval and live LLM synthesis. The goal is one end-to-end query with real graph data, real vector retrieval and evidence-backed LLM synthesis. A revised critical path is required: ownership, safe parallelism, consolidated validation and review, time and cost, gates and stops, the option P fallback, cleanup and evidence, and documentation work in parallel. (Supersedes the 19:00 target of H14-23 and the S6 18:15 stop of H14-24; the new stop times follow in the revised plan.) |
| H14-26 | 2026-11-29 | **Clarifications.**<br>(a) The hard teardown start stays at **21:15 CST**.<br>(b) The real automatic shutdown mechanisms must be verified; a Terraform stop-time precondition does not terminate an existing resource.<br>(c) Reconcile the staged-file count: it is 13, not 14.<br>(d) Verify the Session Manager plugin locally before any billable resource.<br>(e) No temporary loader credentials until the IAM role exists and the gate is approved.<br>(f) Proceed with the approved implementation sequence immediately after the human confirms commit A. |
| H14-27 | 2026-11-29 | **G-F0 decisions.**<br>• **APPROVED:** option F with the SSM port-forwarding loader; IN14-4, Sv14-1, the extended T14-3, full check 3, and both independent reviews (R-P14-3a, R-P14-3b).<br>• **APPROVED:** a narrow §8.3 exception. R-P14-3a, read-only, may run while service-engineer edits unrelated files. No overlapping editing agents. Reviewed inputs are revalidated if they change.<br>• **APPROVED WITH CONDITIONS:** preliminary network and loader-host plans before commit B. Before the apply, all relevant inputs, dependencies, variables, state assumptions and checksums are verified against the accepted commit. Plans are regenerated if binding cannot be established.<br>• **APPROVED:** L9-7 does not block live synthesis with the grammar planner, subject to reviewer confirmation and explicit disclosure.<br>• **No** optional EventBridge Scheduler. The supervised teardown starts at 21:15 CST.<br>• TLS verification, private networking, least privilege and secure handling of temporary credentials are kept.<br>• Begin evidence indexing now.<br>The $25 budget and the separate human execution gates remain; W4 stays closed. The human is completing commit A and the prerequisite checks. |
| H14-27 (checks) | 2026-11-29 | **Human-reported read-only prerequisite results, recorded under H14-27:**<br>• **Tools and identity:** Session Manager plugin 1.2.896.0 installed. AWS authentication succeeded in the expected project account.<br>• **Graph bucket:** the S3 bucket is accessible in us-east-2. The graph output holds **984 objects** (983 historically), 70,677,599 bytes (matches). **The extra object is unexplained.** The completion marker SHA-256 matches exactly. The Terraform base-bucket binding is a **MATCH**.<br>• **Spend:** Cost Explorer shows about **$0.00** net unblended for October and November; billing lag and credits are caveats.<br>• **Inventory:** no Neptune, ECS, active EMR or running EC2. Only the expected S3 gateway endpoint exists.<br>• **Bedrock:** Titan V2 agreement, authorisation, entitlement and Regional availability all passed. The Haiku 4.5 US inference profile is `us.anthropic.claude-haiku-4-5-20251001-v1:0`.<br>• **Session Manager:** `ssm:StartSession` simulation gives **explicitDeny**, with AllowedByOrganizations=false, no matched statements, no missing context and no boundary result. This is **an organisation-level (SCP) denial: a potential blocker for option F's SSM loader.**<br>The human authorises continued local implementation, but **no billable deployment**. No bypassing of organisation controls and no IAM or SCP change. W4 stays closed. |
| H14-28 | 2026-11-29 | (about 17:23 CST) **APPROVED:** the MA1 and m1 repair (R-P14-3b), with the matching regression pins, separate agent ownership and an independent review. Begin immediately. Recalculate the critical path from the actual time. **Neither option P nor IN14-5** until the human provides the organisation simulation results and approves the loader approach. Keep all successful validation evidence. Disclose the hook timeouts, the overlaps and the marker-relevance finding (R-P14-3a F1). Hooks are not disabled or weakened. $25 budget, 21:15 hard teardown start, separate human gates, and verified cleanup by midnight are unchanged. No billable deployment; W4 stays closed. |
| H14-29 | 2026-11-29 | **Organisation simulation results (human-run):** **explicitDeny** (AllowedByOrganizations=false) for `ec2-instance-connect:OpenTunnel`, `ec2-instance-connect:SendSSHPublicKey`, `ec2:CreateInstanceConnectEndpoint`, `ec2:DeleteInstanceConnectEndpoint`, `ecs:RunTask`, `ecs:RegisterTaskDefinition`, `neptune-db:connect` and `rds:CreateDBCluster`; `iam:PassRole` allowed. **Decisions:**<br>(1) MA1 and m1 repair still approved, with regression tests and an independent review.<br>(2) **No** IN14-5 and **no** ECS loader alternative.<br>(3) **Option P is the revised deployment target**, subject to permission verification and separate human gates.<br>(4) The option F implementation and evidence are kept, and implemented infrastructure is clearly distinguished from deployed infrastructure.<br>(5) A consolidated read-only permission check for option P is provided.<br>(6) The exact next human commands for the graph-object discrepancy and the set-1 plans are provided.<br>(7) Tonight's schedule is recalculated through Phases 15-17 and submission.<br>The organisation restrictions are documented as **external deployment blockers.** **Option P is not claimed to satisfy the complete end-to-end requirement.** No bypass and no IAM or SCP change. $25 budget, 21:15 hard teardown start, verified cleanup by midnight. W4 stays closed. |
| H14-30 | 2026-11-29 | (about 17:45 CST) **Corrected simulation; supersedes H14-29's blocker conclusion, and both result sets are kept.**<br>• **The human inspected the Organizations policies** from the management account:<br>&nbsp;&nbsp;– BudgetsSpendLimitDenyNewWorkloads has no attached targets;<br>&nbsp;&nbsp;– ManagedAccountSecurityControlPolicy (attached at Root) does not deny the required operations;<br>&nbsp;&nbsp;– AdvancedModeRegionRestrictionSecurityControlPolicy (attached at Root) permits ordinary regional operations in us-east-2.<br>• **The earlier simulation omitted `aws:RequestedRegion`.** With `ContextKeyName=aws:RequestedRegion, ContextKeyValues=us-east-2, ContextKeyType=string`, **all 11 actions are allowed, with AllowedByOrganizations=true:** `ssm:StartSession`, `ec2-instance-connect:OpenTunnel`, `ec2-instance-connect:SendSSHPublicKey`, `ec2:CreateInstanceConnectEndpoint`, `ec2:DeleteInstanceConnectEndpoint`, `ecs:RunTask`, `ecs:RegisterTaskDefinition`, `iam:PassRole`, `neptune-db:connect`, `rds:CreateDBCluster`, `dynamodb:CreateTable`.<br>• **Why the first result was wrong:** the policy simulator evaluates a missing condition key as absent. A Region-restriction Deny written with a negated condition on `aws:RequestedRegion` (for example StringNotEquals over an allowed list) therefore matches when the key is absent, which produced explicitDeny. Real requests always carry the Region, so the first result was a simulation artefact. This explanation is inferred from the human's policy inspection; the policy text is not in the repository.<br>• No AWS policy was modified. Resource-specific permissions and live connectivity remain **unverified**.<br>**Decisions:**<br>(1) **Option F is reassessed with the ORIGINAL IN14-4 SSM loader.** No IN14-5 and no ECS loader alternative.<br>(2) Continue the MA1 and m1 repair and the regression tests.<br>(3) Provide a revised critical path immediately.<br>(4) Priority: one complete evidence-backed collaboration query.<br>$25, the separate human gates and the 21:15 hard teardown start are unchanged. No billable deployment yet; W4 stays closed. |
| H14-14 | 2026-11-28 | **Scheduling:** W4 is not moved to Sunday morning automatically, because the human has limited availability on Sunday. Both deployment-critical repairs are prioritised tonight. W4 timing is reassessed after validation, packaging, cost verification and plan approval. No billable window starts unless the human can supervise it through verified cleanup. The ER v2 repair remains outstanding and is not represented as complete. |

Orchestrator events:
- 2026-11-28, about 22:45 CST: ER14-1 was dispatched to entity-resolution-engineer, in the
  background, with a 60 min budget. It is the only active agent.
- Guard block, not retried: an orchestrator `grep` whose text named the deploy script was blocked
  ("only deploy-engineer may execute it"). This is a known text over-block. The header was read
  with the Read tool instead.
- 2026-11-28, about 22:55 CST: ER14-1 returned **BLOCKED-ON** (agent-reports/ER14-1.md). The
  first real `er-cluster-v2` run failed with exit 1: 426 F9 decision-reference errors, because the
  G11-1 cannot-link citations conflict with the F9 own-sides rule. Nothing was published and no
  repository change was made. The orchestrator verified the log line and the tree. The Spark step
  was **not** dispatched. The lane waits for a human decision.
- 2026-11-28, about 23:05 CST: St14-1 (storage-engineer, read-only, writes nothing in the
  repository, no AWS) was dispatched in the background with a 40 min budget, for the historical
  graph discovery under H14-7. No editing agent is running (§8.3 rule 2).
- 2026-11-28, 23:14 CST: St14-1 returned **BLOCKED-ON** (agent-reports/St14-1.md).
  - e301 is located, and the marker and file count are verified by the orchestrator.
  - The loader is conditionally compatible: same-bucket condition; real-Parquet decode unverified.
  - **No `activate` CLI exists, so the runtime cannot select any run** (verified at
    `StorageLoadMain.scala:95-106` and `STORAGE.md:2897`).
- 2026-11-28, about 23:25 CST: St14-2 was dispatched to storage-engineer in the background, with a
  60 min budget. It is the only editing agent. IN14-1 waits for it (§8.3).
- 2026-11-28, about 23:52 CST: St14-2 returned COMPLETE as reported by the agent, unverified until
  the full check and the review (agent-reports/St14-2.md). It changed only `modules/storage/**`.
  The e301 decode was clean locally. The agent disclosed three guard denials, and (b) is referred
  to the human.
- 2026-11-28, about 23:55 CST: IN14-1 was dispatched to infra-engineer in the background, with a
  45 min budget. It is the only editing agent.
- 2026-11-29, 00:42 CST: IN14-1 returned **BLOCKED-ON test-engineer** (agent-reports/IN14-1.md).
  - The script and README changes are done.
  - The tests belong in `tests/**`. Routing them to infra-engineer was the orchestrator's
    work-order error.
  - Two static assertions fail as expected, because they pin the old text.
  - The overrun was small (47 of 45 min). The St14-2 "stalled" notification arrived after its
    hand-back and was harmless.
  - The Stop hook's timeout records are time limits, not test failures; there was no hook-owned
    full run.
- 2026-11-29, about 00:45 CST: T14-1 was dispatched to test-engineer (`tests/**` only), with a
  40 min budget. It is the only editing agent. This is a routed BLOCKED-ON (CLAUDE.md rule 3),
  on paths different from IN14-1's.
- 2026-11-29, 01:42 CST: T14-1 (test-engineer) **stalled with no hand-back report**: "no progress
  for 600s". It ran 57 of 40 min, an **overrun (§8.3 rule 3)**. Its last output said "P13ScriptsSuite
  part of the run is still going". Treated as FAILED or unreported.
  - Files present: `tests/.../infra/GuardedScriptsStaticSuite.scala` (+144/−17) and the new
    `tests/.../infra/ApprovalTreeCheckSuite.scala`.
  - No sbt process was running, and no agent is editing.
  - The orchestrator will not start another agent on `tests/**` without asking the human.
- 2026-11-29, 01:43 CST: the orchestrator started the single §8.2/H14-11 `sbt -batch check`
  covering St14-2, IN14-1 and T14-1. Log: scratchpad `full-check-p14.log`.
- 2026-11-29, about 01:45 CST: R-P14-1 (code-reviewer, read-only) was started in parallel with the
  orchestrator's check (the R-P13-2 precedent). It returned at about 02:15 with **REQUEST-CHANGES**
  (reviews/R-P14-1.md): M1, a newline bypass of the plan-checksum binding that existed before; M2,
  two T14-1 tests expected to fail until M1 is fixed; M3, T14-1 has no report. Plus 5 minor findings
  and 2 nits. At 02:17 the full check was still running (Spark suites).
- 2026-11-29, 02:51 CST: full check 1 **FAILED: EXIT=1**, 4139 s, inputs `9c0b58bb…`
  (verification/full-check-1.md).
  - 2 `ApprovalTreeCheckSuite` failures confirm M1.
  - 3 `T10ApiContractSuite` failures were load-induced: the isolated rerun passed 8 of 8 in 17.6 s.
  - Not accepted. X′ is not ready.
- 2026-11-29, 08:24 CST: H14-15..H14-19 recorded. No sbt process running. IN14-2 dispatched to
  infra-engineer in the background, 35 min budget, the only editing agent. Planned sequence
  (one editor at a time, §8.3): IN14-2, then T14-2 (test-engineer, 30 min), then St14-3
  (storage-engineer, docs only, 15 min), then full check 2 (orchestrator), then R-P14-2.
- 2026-11-29, about 08:48 CST: IN14-2 returned **BLOCKED-ON test-engineer** within budget
  (agent-reports/IN14-2.md). The orchestrator confirmed the focused log: 113 total, 1 failed (the
  old single-call pin at `GuardedScriptsStaticSuite.scala:430`); both M1 tests pass. A Stop-hook
  `sbt check` timed out at 795 s during the repair (time limit, overlapped the agent's focused run).
- 2026-11-29, 08:50 CST: T14-2 dispatched to test-engineer under H14-16, 30 min hard budget, with
  the re-pin added to its work order. The only editing agent.
- 2026-11-29, about 09:08 CST: T14-2 **stalled with no hand-back report** (inside its 30 min
  budget). The orchestrator verified the work product: the focused run at 08:55, after the last test
  edit at 08:50, passed 113 of 113; the two M1 tests are unchanged; the binding is re-pinned to
  exactly two calls (agent-reports/T14-2.md). Guard incidents are unknown. No rerun on `tests/**`.
- 2026-11-29, 09:10 CST: St14-3 dispatched to storage-engineer under H14-17 (`STORAGE.md` only,
  15 min). The only editing agent.
- 2026-11-29, about 09:28 CST: St14-3 returned COMPLETE as reported by the agent
  (agent-reports/St14-3.md), `STORAGE.md` only, no guard blocks. New disclosure: the services do not
  check Neptune's ACTIVE run, so `activate` must be given `--neptune-cluster-id` in W4.
- 2026-11-29, about 09:30 CST: the orchestrator started **full check 2**, the single H14-18 run
  (scratchpad `full-check-2.log`). No editing agent is running. R-P14-2 (code-reviewer, read-only)
  was started in parallel (the R-P14-1 precedent).
- 2026-11-29, about 09:55 CST: R-P14-2 returned **APPROVE, conditional** on full check 2 passing
  and the human's `bash -n scripts/deploy.sh` (reviews/R-P14-2.md). Four minor findings (mi1-mi4) and
  four nits are open; the human decides fix or defer.
- 2026-11-29, about 09:59 CST: **overlap disclosed (H14-18).** A Stop-hook `sbt check` ran during
  full check 2 and was stopped at its 791 s budget. The hook starts its own run when it decides the
  inputs are not current; the orchestrator cannot prevent this without disabling the hook, which
  H14-18 forbids. Full check 2 was still running at 10:00 (87,492 log lines, no failure yet). Any
  T10 timeout in full check 2 must be read with this overlap in mind.
- 2026-11-29, 10:06 CST: **full check 2 PASSED: EXIT=0**, 2244 s, 4537 tests (4535 passed, 2
  skipped, 8 ignored, 0 failed), inputs `d3779240e2c5c7d45e358dd078a5a627c4bc8e158c55dc611bd2c4e18e7d061d`
  over 800 files, marker written (verification/full-check-2.md). T10 passed in the full run. The
  St14-2, IN14-1/IN14-2, T14-1/T14-2 and St14-3 work is accepted under §8.2, subject to the human's
  `bash -n scripts/deploy.sh` (R-P14-2 condition (b)). Commit draft: x-prime-commit-draft.md.
- Guard block, not retried: a compound command reading the test marker (B2 over-block); the Read tool
  was used instead.
- 2026-11-29, about 13:25 CST: H14-20 and H14-21 recorded. The orchestrator wrote prompt.md
  (the six human messages, verbatim from the session transcript), human-gate.md, closure.md,
  handback.md, progress-ledger.md, commit-instructions.md and submission-checklist.md. Documentation
  only; no relevant file changed, so no rerun of the full check. No Git, AWS or Terraform action.
- 2026-11-29, about 13:46 CST: IN14-3 dispatched to infra-engineer (H14-24(1), 25 min,
  `scripts/smoke-test.sh` only). It is the only editing agent. S14-4 (read-only survey) was running.
- 2026-11-29, about 13:47 CST: S14-4 returned (agent-reports/S14-4.md). **BLOCKER:** there is no
  in-VPC path for `load-neptune` (no loader host or task in any root; the CLI is profile-only). So
  no runtime query is possible today without new infrastructure or code, estimated at 2.5-3 h,
  which passes the 18:15 teardown stop. Offline mode makes no Bedrock call; the deployed runtime
  never reads S3 Vectors. The plan is revised to options P, F and N (live-deployment-plan.md); P is
  recommended.
- Guard block, not retried: a Bash heredoc appending to live-deployment-plan.md mentioned the
  Terraform apply phrase. This is the known over-block; the Edit tool was used instead.
- 2026-11-29, about 14:05-14:25 CST: S14-5a and S14-5b (read-only, in parallel; no editing agent,
  test marker current) were dispatched and returned (agent-reports/). Recommended loader: SSM port
  forwarding through an SSM-only EC2 host (no application code change). Live synthesis and semantic
  retrieval need a config change and an image rebuild, and have never run live. The orchestrator
  wrote option-f-plan.md (PROPOSED).
- 2026-11-29, 14:37 CST: **commit A** `58399dc` committed and pushed by the human. The orchestrator
  checked it read-only: HEAD = origin/main, 52 files, 0 trailers (commit-A.txt). IN14-4 was
  dispatched to infra-engineer (70 min), the only editing agent. The orchestrator wrote
  evidence-index.md and human-commands-set1.md (the set-1 plan commands).
- 2026-11-29, about 14:49 CST: IN14-4 returned **BLOCKED-ON test-engineer**
  (agent-reports/IN14-4.md). fmt and validate pass. Four focused failures, all caused by the 13th
  root: TerraformSourceSuite:39 and P13ScriptsSuite:86, :119, :199.
- 2026-11-29, 14:51 CST: R-P14-3a (code-reviewer, read-only security review of IN14-4) was
  dispatched. No editing agent is running, and the test marker is current: none of the IN14-4
  files is §8.1-relevant. The Sv14-1 work order is written and waits for the model ID (G-F1).
- 2026-11-29, 14:51 CST: the IN14-4 focused run finished: 188 total, 4 failed (the four 13th-root
  pins), 184 passed. No sbt process is left running.
- 2026-11-29, about 14:53 CST: Sv14-1 dispatched to service-engineer (30 min), the only editing
  agent. R-P14-3a runs at the same time under the H14-27 exception. The orchestrator wrote
  ssm-blocker-assessment.md, recommending approach E (EC2 Instance Connect Endpoint, Terraform only)
  if the organisation permits it, with B (an ECS loader task) as the alternative.
- 2026-11-29, about 15:00 CST: R-P14-3a returned **APPROVE (security scope of IN14-4)**
  (reviews/R-P14-3a.md). The SSM-access parts are moot under the SCP denial. F1 (process: the
  marker relevance gap) and M1-M3 are recorded.
- 2026-11-29, about 15:25 CST: Sv14-1 returned COMPLETE as agent-reported (agent-reports/Sv14-1.md).
  services/test passed 154 of 154; it overran its budget by a few minutes. Two `tests/**` pins are
  routed to T14-3.
- 2026-11-29, 15:28 CST: T14-3 (extended) dispatched to test-engineer (45 min), the only editing
  agent. Its scope excludes the SSM-specific pins, pending the loader-access decision.
- 2026-11-29, about 16:00 CST: T14-3 returned **with a full report**, BLOCKED-ON orchestrator
  (agent-reports/T14-3.md). The focused run passed 252 of 252.
- 2026-11-29, 16:06 CST: **full check 3** was started by the orchestrator (scratchpad
  `full-check-3.log`). It covers IN14-3, IN14-4, Sv14-1 and T14-3. R-P14-3b (code-reviewer,
  read-only) runs in parallel. No editing agent is running.
  - If the loader access moves to an EICE (IN14-5), the infra and test delta will need its own
    focused run, review and one more full check. That is disclosed; nothing else can be accepted
    without a full check anyway.
- 2026-11-29, about 16:19 CST: a Stop-hook `sbt check` overlapped full check 3 and was stopped at its
  budget. Disclosed. At 16:19 full check 3 was still running, with no error lines yet.
- 2026-11-29, about 16:20 CST: R-P14-3b returned **REQUEST-CHANGES** (reviews/R-P14-3b.md).
  - MA1: `bedrock.max-tokens` has no effect; the effective output bound is 2000. The fix is
    `budgets.max-output-tokens = 1024`.
  - m1 is about the timeout comments; m2 and n1-n4 are minor.
  - **L9-7 ruling confirmed on the code.** It must be disclosed as superseding
    `phase-09/acceptance-gate.md:147-148` and `R-P9-5.md:96`.
  - The Sv14-1 changes are not accepted until MA1 is resolved or explicitly accepted by the human.
- 2026-11-29, 16:45 CST: **full check 3 PASSED, EXIT=0.** 2407 s; 4,578 tests (4,576 passed, 2
  skipped, 8 ignored, 0 failed); inputs `42b9cf1e…`, 802 files; marker written
  (verification/full-check-3.md). Sv14-1 is held on R-P14-3b MA1.
- 2026-11-29, about 17:25 CST: Sv14-2 dispatched to service-engineer (15 min), the only editing
  agent. The critical path was recalculated in option-f-plan.md: about 0 min of slack, and an
  estimated 25-35 % chance of a live query before 21:15 if IN14-5 is approved at about 17:40.
- Disclosures kept, as H14-28 requires: the Stop-hook timeouts and the overlaps with full checks 2
  and 3; R-P14-3a F1 (the §8.1 marker-relevance gap, not yet repaired; it needs factory-engineer and
  build-engineer with ratification). Hooks unchanged.
- 2026-11-29, about 17:27 CST: Sv14-2 returned COMPLETE as agent-reported (agent-reports/Sv14-2.md):
  services/test passed 154 of 154. T14-4 was dispatched, and its scope was extended under H14-30 to
  the SSM pins.
- 2026-11-29, about 18:06 CST: T14-4 returned BLOCKED-ON orchestrator. Its focused run passed 73 of
  73 (log `t144.log`, verified). It added LoaderHostSsmSuite. Another "stalled 600 s" notice followed
  the hand-back and is harmless.
- 2026-11-29, 18:08 CST: **full check 4** started (scratchpad `full-check-4.log`), covering Sv14-2
  and T14-4 together with every earlier uncommitted change. R-P14-3c (read-only) runs in parallel.
  No editing agent is running.
- 2026-11-29, about 18:25 CST: R-P14-3c returned **APPROVE, conditional on full check 4 EXIT=0**
  (reviews/R-P14-3c.md). MA1 is closed. m1-r, m2, n1, n3 and n4 are open as minors or nits. The
  T14-4 report is now archived (agent-reports/T14-4.md), which closes the reviewer's evidence-gap
  finding.
- 2026-11-29, 18:46 CST: **full check 4 PASSED, EXIT=0.** 2323 s; 4,585 tests (4,583 passed, 2
  skipped, 8 ignored, 0 failed); inputs `f7d4cf21…`, 803 files; marker written
  (verification/full-check-4.md). R-P14-3c's condition is met. Commit B can now be prepared. The
  human's set-1 plans had not arrived by the 18:45 stop, so the orchestrator recommended finishing
  option P only and asked the human to decide.
- Time correction: the earlier "about 00:05" and "about 23:50" stamps were orchestrator estimates
  and were wrong. The system clock read 23:14 CST at the St14-1 return, and the stamps above have
  been corrected.
- Guard block, not retried: an orchestrator Bash heredoc that appended Markdown to
  execution-plan.md was blocked because its text mentioned the Terraform apply phrase. This is a
  text over-block. The addendum was written with the Edit tool, the documented route (§8,
  residual risks).
