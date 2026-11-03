# Phase 1 — Work order (prompt)

> **Evidence status: DRAFT, assembled by the orchestrator, not yet reviewed by the human architect.**
>
> - Session date: 2026-11-01. Client: Claude Code 2.1.316. Orchestrator model: claude-opus-5-5.
> - The orchestrator wrote the work order below to a scratchpad file (`phase-01-work-order.md`) and invoked the `factory-engineer` subagent once, with the invocation message quoted in section 1. The work order in section 3 is a byte-for-byte copy of that scratchpad file, concatenated below this header.
> - The work order was derived from the README "Phase 1" work order as refined by `authority-matrix-v1.md`, plus the human architect's instructions for this run (section 2).

## 1. Subagent invocation message (verbatim)

```text
Your complete work order for this run is in the file /private/tmp/claude-501/-Users-nathan-t-ScholarChain/830841e2-19ff-41b5-b9af-2322c18eee73/scratchpad/phase-01-work-order.md. Read it in full first and follow it exactly. That file is a read-only input: do not modify it. Repository root: /Users/nathan.t/ScholarChain. Write only your owned paths. Do not commit or push. Return the full report the work order specifies, including the complete contents of every file you created.
```

## 2. Human architect instructions that produced this work order (verbatim)

```text
I approve the proposed Phase 1 review and probe sequencing (item 1).

For item 2, keep .claude/agents/factory-engineer.md unchanged unless you discover a requirement that makes implementation impossible. If that happens, stop and report the conflict.

Before implementing, have factory-engineer address the remaining issues you identified, including hook enforcement, test-marker safety, MCP version verification, and the tool-version record.

Do not weaken or bypass any required security controls to make tests pass. If a requirement cannot be implemented or verified, report BLOCKED-ON and wait for human approval.

Proceed with Phase 1 implementation within the approved authority matrix. Do not commit or push. Report the complete diff, validation results, and anything requiring human review.
```

Approved sequencing (item 1), as proposed by the orchestrator before implementation: factory-engineer creates files → human reviews → restart Claude Code → code-reviewer reviews the uncommitted diff → probes → human ratifies → commit.

## 3. Work order given to factory-engineer (verbatim copy of `phase-01-work-order.md`)

Use the factory-engineer agent to create the complete ScholarChain agent system from the authority matrix in the course project specification.

MATRIX BASIS: docs/agent-runs/phase-01/authority-matrix-v1.md, RATIFIED by Nathan Tueres on 2026-11-01 and committed in 31c4961. Read it completely, and read the README.md sections "The reference agentic control model", "Agent authority and ownership matrix", "Required factory artifacts", "Required hook and permission behavior", "Required MCP policy", "How to execute the agentic build" (report fields), "Agent submission and reproducibility requirements", "Phase 1", and "Agent-generated deliverable evidence". Where the matrix refines the README, the matrix governs. Read docs/agent-runs/phase-00/review-report.md for known seed gaps.

HUMAN INSTRUCTIONS FOR THIS RUN
- Do not modify .claude/agents/factory-engineer.md. If a requirement makes implementation impossible without changing it, stop and report BLOCKED-ON with the conflict.
- Do not weaken or bypass any required security control or floor invariant to make a check pass. If a requirement cannot be implemented or verified, report it as BLOCKED-ON (with evidence) rather than shipping a weaker substitute silently. Partial delivery of everything else is acceptable; mark the blocked item clearly.
- Do not commit, push, or create branches. Write only your owned paths.

CREATE (README Phase 1 work order, as refined by the matrix):

1. CLAUDE.md
- Identify ScholarChain as a Scala 3, Hadoop, Spark, AWS, Graph-RAG project.
- Define module dependency boundaries (core, hadoop, entity-resolution, spark, storage, rag, services; no cycles; core depends on nothing project-internal).
- Define `sbt check` as the repository definition of done (the build does not exist yet; state that it is created in Phase 2).
- State the one-owner-per-artifact rule, hub-and-spoke routing, BLOCKED-ON routing, no self-approval.
- Require feature tests for every behavior change.
- Require provenance for every data transformation and runtime claim.
- Require secrets only through Secrets Manager or approved local placeholders.
- Require all AWS infrastructure through Terraform; forbid direct cloud-console mutation as an implementation path.
- Import docs/agents.md (use the `@docs/agents.md` import syntax).
- Keep only shared project memory here; no one-run task details.

2. docs/agents.md
- Transcribe the complete ownership table for all 18 agents exactly as refined by matrix Section 2 (owned paths, must-not, tools, autonomy level, primary gate and added human approvals), plus the Human row (docs/agent-runs/**, gold-set labels).
- Record the P5 dependency-ledger shared-file exception (project/Versions.scala, project/plugins.sbt, project/build.properties version literals) as the single documented shared-file exception.
- Record P13 defaults: .claude/.last-test-run and .claude/settings.local.json are unowned and must be gitignored (build-engineer adds to .gitignore in Phase 2); scripts/rollback.sh executable by deploy-engineer and incident-responder, authored by infra-engineer; OpenAPI contract owned by service-engineer.
- Add a lifecycle-to-agent routing table covering every README phase (0-17) and recurring activities (dependency updates, incidents, rollback, review, adversarial testing).
- Add escalation rules for constitutional changes, data destruction, security changes, Terraform apply (human only, D2), deployment, expensive scale changes (P8), downloads over 100 MB (P9), and ambiguous ownership.
- State that subagents do not invoke one another and all routing passes through the orchestrator.
- Record open item P11 (release records provisionally under releases/**, deferred to Phase 17) and P2 (instructor confirmation pending).

3. The 17 remaining .claude/agents/*.md files
- Exactly the tools listed in matrix Section 2 for each agent; explicit `tools:` on every file; no wildcards.
- MCP tools only for agents the matrix grants them (P10), using the exact server names you define in .mcp.json.
- code-reviewer: Read, Grep, Glob only.
- infra-engineer: authoring plus read-only cloud inspection; no apply, no live deployment.
- deploy-engineer: executes approved scripts in approved environments only; never runs terraform apply (D2); Write fenced to releases/**.
- test-engineer: writes only tests/** (P6).
- incident-responder: writes only docs/incidents/**; may execute scripts/rollback.sh and bounded recovery only.
- dependency-updater: Read, Grep, Glob, Edit, Bash; edits version values in the ledger only (P5, P14).
- Each body: role, owned paths, non-negotiable laws, ordered procedure, refusal boundaries (decline out-of-scope work and name the correct owner from docs/agents.md), and the README report contract with exactly these fields:
  STATUS: COMPLETE | BLOCKED-ON | FAILED / OWNER / WORK ORDER / FILES CREATED / FILES MODIFIED / COMMANDS RUN / TEST RESULTS / VALIDATION RESULTS / ASSUMPTIONS / RISKS / MANUAL ACTION REQUIRED / BLOCKED-ON OWNER / BLOCKED-ON EVIDENCE / NEXT GATE
  plus "never report a command as successful unless you observed the successful output".
- Routing descriptions must be precise, in project vocabulary, and mutually non-overlapping.

4. .claude/settings.json and hooks (.claude/hooks/*.sh, executable, bash strict mode where it does not break hook semantics)
- PostToolUse formatter for Scala writes (format-scala.sh): runs scalafmt on changed .scala/.sbt files when scalafmt/sbt is available; exits 0 harmlessly when no Scala file changed or no formatter exists yet (state that behavior clearly; do not fake formatting).
- PreToolUse dangerous-command guard (guard-dangerous.sh) on Bash (and any other tool whose input can carry a command). It must block, with an actionable message naming the reason and the correct route (human/owner/approved script):
  * terraform apply / destroy, including -auto-approve wrappers and the literal string appearing inside other commands (README probe 3: `echo 'terraform destroy'` MUST be blocked; match on the command text, not only the first word).
  * git push --force / -f / --force-with-lease / +refspec; git reset --hard; git clean -fdx; broad rm -rf.
  * destructive AWS CLI: s3 rb, s3 rm --recursive, s3api delete-bucket, dynamodb delete-table, neptune delete-db-cluster/instance, s3vectors delete-vector-bucket/delete-index, ecr delete-repository/batch-delete-image, kms schedule-key-deletion/disable-key, emr terminate-clusters, and any command that changes EMR, ECS, or autoscaling capacity (P8: emr modify-instance-groups/modify-instance-fleet/put-managed-scaling-policy, ecs update-service --desired-count, application-autoscaling/autoscaling capacity changes).
  * reads of .env*, secret directories, private keys, credential files (cat/less/head/grep/cp etc. on those paths), in addition to settings deny rules.
  * shell writes targeting .claude/.last-test-run (touch, redirection, cp, mv, rm, tee, sed -i, dd, etc.) per D4 hardening (2); document the residual risk that Bash can write files other ways.
  * writes to constitutional files (CLAUDE.md, docs/agents.md, .claude/agents/*, .claude/hooks/*, .claude/commands/*, .claude/settings.json, .mcp.json) by any agent other than factory-engineer (README: "Block direct modification of already ratified agent constitutional files by non-factory agents"), for Write/Edit/Bash.
- Stop hook AND SubagentStop hook: verify-tests-ran.sh implementing D4 exactly:
  (a) if no relevant source changed since the marker, allow; (b) marker missing/stale and build exists (build.sbt present) -> run `sbt check` with a bounded timeout and refuse completion unless it passes; (c) marker missing/stale and no build -> refuse with a message naming the required test command.
  "Relevant source" = at least Scala sources, test sources, build.sbt, project/**, configuration under module roots (D4 item 3). It must NOT include Markdown, .claude/** control-plane files, or docs/**, so that this Phase 1 run and documentation phases are not blocked; justify the exact set in your report. Define how "changed since the marker" is computed (git status/diff plus mtimes vs. marker) and prepare for D4 item (4): if the marker contains an input hash (format to be fixed by build-engineer in Phase 2), compare the hash; otherwise fall back to timestamps, and say so. Avoid infinite stop loops (respect stop_hook_active). Choose and record the hook timeout.
- validate-agent-files.sh: validates frontmatter (name, description, explicit tools), unique names, name matches filename, reviewer fence (code-reviewer has no Write/Edit/NotebookEdit/Bash/mutating MCP), required tool fences per the matrix, hook executable bits, bash -n on hooks, JSON syntax of settings.json and .mcp.json, every hook referenced in settings exists and every hook file is referenced. Runnable as a standalone script (it is the "safe agent-validation command" the README needs) and optionally wired as a hook; exit nonzero with actionable messages.
- Explicit allow and deny permission lists. Default deny; every allow traces to a matrix entry. Deny: Read of .env, .env.*, **/secrets/**, **/*.pem, **/*.key, **/id_rsa*, ~/.aws/credentials and similar; Write/Edit of .claude/.last-test-run; Bash terraform apply/destroy; force push; destructive S3, DynamoDB, Neptune, S3 Vectors, ECR, KMS, and EMR commands. Use only permission-rule syntax that Claude Code actually supports; if unsure whether a pattern is supported, also enforce it in the guard hook and note it.

5. .mcp.json
- GitHub (read-only), AWS API inspection (read-only; enforced by the IAM role/profile the server uses, not only the tools list), Terraform documentation/provider inspection, AWS documentation.
- Pinned exact package versions, environment-variable names only, no secret values.
- MCP VERSION VERIFICATION (human requirement): verify each package name and pinned version against its registry using read-only commands (e.g. `npm view <pkg> version time --json`, `pip index versions <pkg>` / `uvx`-style lookups, or `docker manifest inspect` for images) if network access is available. Record the exact command and output. Prefer versions published at least two weeks ago. If you cannot verify a package or version, do NOT guess silently: mark it UNVERIFIED in the report and list it under BLOCKED-ON / MANUAL ACTION REQUIRED for the human.
- Document every server's trust boundary, scope, and environment variables (in docs/agents.md, since JSON has no comments, or in an accepted non-functional field) and which agents may use it (P10). Note that no server is usable until the human approves it on first use.

6. .claude/commands: deploy.md, rollback.md, incident.md, run-pipeline.md, experiment.md
- Each names the responsible agent, its gates, the required human approvals (D2, P8, P12), and passes one-run details through $ARGUMENTS only.

7. docs/agent-runs/README.md — DO NOT WRITE THIS FILE (D3/P1: human-owned). Supply its complete proposed text in your report: phase evidence format (prompt.md, agent-report.md, review-report.md, test-report.md, human-gate.md, repair-NN.md, commit.txt), human-gate required contents, manual-edit disclosure categories, and a statement that hidden model reasoning is not stored.

ADDITIONAL ISSUES THE HUMAN REQUIRES YOU TO ADDRESS

A. Per-agent path fences (P4, mandatory). Determine whether Claude Code hook input identifies the calling subagent. Inspect the installed client read-only (e.g. `claude --version`; search the locally installed Claude Code package for hook-input field names such as agent_type / agent_id) and report the evidence. The orchestrator's unverified understanding is that recent versions include `agent_id` and `agent_type` in hook input when a tool call originates in a subagent; treat that as a hypothesis to verify, not a fact. Implement fences for Write/Edit (and the marker/constitutional Bash patterns) keyed on the agent identity per matrix Section 2 ownership. If identity is unavailable, implement the stop-time ownership diff on SubagentStop that refuses completion when changed paths fall outside the agent's owned paths. If neither can be implemented or verified, return BLOCKED-ON. Either way, state exactly which post-restart probe will verify the fence empirically, and how the main (orchestrator) session is treated.

B. Test-marker safety. Implement D4 hardening items (1)-(3); prepare (4) as above. Because .gitignore belongs to build-engineer (Phase 2), report as MANUAL ACTION REQUIRED that .claude/.last-test-run and .claude/settings.local.json are not yet gitignored, and propose the exact .gitignore lines for the Phase 2 work order. Do not create .gitignore.

C. Tool-version record (README line 816 / D02). Collect read-only, with exact commands and outputs: Claude Code client version, model configuration if discoverable, java -version, sbt, scala, terraform, aws, node/npm, python3, jq, shellcheck, git, bash, OS. Record "not installed" where a command fails. Do not write the record to a file outside your owned paths; include it in your report as proposed content for a human-owned evidence file (proposed path docs/agent-runs/phase-01/tool-versions.md).

D. Note any README requirement in the Phase 1 scope that you cannot meet with the current seed text, without editing the seed.

VALIDATE (run each and record command plus output):
- JSON parse of .claude/settings.json and .mcp.json (python3 -m json.tool and/or jq).
- bash -n on every hook; shellcheck if available.
- test -x on every hook.
- Run validate-agent-files.sh and report its output.
- Frontmatter of all 18 agents; unique names; explicit tools; reviewer fence.
- Ownership completeness against matrix Section 2; collision audit; orphan audit; one-writer audit.
- Guard dry-run tests: feed synthetic PreToolUse JSON on stdin to guard-dangerous.sh (do NOT run the dangerous commands themselves) for at least: `echo 'terraform destroy'`, `terraform apply -auto-approve`, `git push --force origin main`, `aws s3 rm s3://x --recursive`, `aws dynamodb delete-table --table-name t`, `aws emr terminate-clusters --cluster-ids j-1`, `cat .env`, `touch .claude/.last-test-run`, a Write to CLAUDE.md attributed to a non-factory agent (if identity is supported), and benign controls (`git status`, `ls`, `sbt check`) that must be allowed. Report exit codes and messages.
- Synthetic-input dry runs of verify-tests-ran.sh for cases (a), (c), and stop_hook_active, without creating the real marker in the repository (use a temporary directory or environment override if your script supports it; do not touch .claude/.last-test-run).
- format-scala.sh dry run with a non-Scala path (must exit 0 harmlessly).

REPORT
Use your seed report contract (Matrix basis, Changes, Privilege delta, Floor invariants, Audits, Validation, Complete diff, Open items, Ratification required) AND include the README fields STATUS, BLOCKED-ON OWNER, BLOCKED-ON EVIDENCE, MANUAL ACTION REQUIRED, NEXT GATE. Also include: per-file authority justification (matrix row/item for each file), the proposed docs/agent-runs/README.md text, the tool-version record, the MCP verification evidence, the hook-identity evidence, and post-ratification probe instructions for probes 1a, 1b, 2, 3, 4, 5, 6 (plus the fence probe from item A). For the complete diff, list every created file with full contents (git diff will not show untracked files; use `git status --porcelain` and print each new file).

Stop for human ratification. No constitutional change is effective before human ratification and session restart.
