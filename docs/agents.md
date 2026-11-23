# ScholarChain agent system: ownership, routing, escalation, and gates

This is the authoritative ownership map (README, "Agent authority and ownership matrix"). It transcribes and refines **authority matrix v1** (`docs/agent-runs/phase-01/authority-matrix-v1.md`, ratified by Nathan Tueres on 2026-11-01, commit `31c4961`). Where the matrix refines the README, the matrix governs. Changes to this file are constitutional: factory-engineer prepares them, and a human ratifies them before they take effect after a session restart.

## 1. Topology

- The main Claude Code session is the **orchestrator**. It is not an agent file. It interprets the human's work order, invokes the owning subagent, reads reports, routes BLOCKED-ON work, and presents results. It does not do specialist work inline. The guard allows it to write only under `docs/agent-runs/**`, to assemble reports.
- **Subagents do not invoke one another. All routing passes through the orchestrator** (hub and spoke). Each subagent starts fresh with its role file, `CLAUDE.md`, the work order, and any prior reports pasted into the work order.
- A blocked agent returns `STATUS: BLOCKED-ON` with evidence and the required owner. The orchestrator routes the dependency to that owner, validates the repair, and reruns the blocked agent in a fresh context.
- No agent approves its own work.
- The orchestrator treats every subagent report as unverified and confirms `sbt -batch check` itself before it accepts any COMPLETE (§8.2).

## 2. Autonomy levels

| Level | Meaning |
|---|---|
| L0 | Read-only. Reports only. |
| L1 | Writes owned paths. Runs local build and tests. No cloud. |
| L2 | Runs approved scripts only, in an approved environment, after a recorded human approval for that run. |
| LC | Writes control-plane files. Nothing takes effect before human ratification and session restart. |

## 3. Ownership map (matrix v1 Section 2)

`(Pn)` and `Dn` refer to matrix v1 Sections 4 and 5. MCP tool groups are expanded in Section 9.

| Agent | Owns (sole writer) | Must not do | `tools:` | Level | Primary gate and added human approvals |
|---|---|---|---|---|---|
| factory-engineer | `CLAUDE.md`, `docs/agents.md`, `.claude/agents/*`, `.claude/hooks/*`, `.claude/commands/*`, `.claude/settings.json`, `.mcp.json` (P13) | Application, data, build, infrastructure, or deployment work; also experiment and documentation artifacts | Read, Grep, Glob, Write, Edit, Bash | LC | Human constitutional ratification and code review; session restart |
| build-engineer | `build.sbt`, `project/*` except ledger version values (P5), `.scalafmt.conf`, local compose files, packaging (`docker/**`), `.gitignore` | Application source, version-only maintenance, Terraform, deployment | Read, Grep, Glob, Write, Edit, Bash | L1 | `sbt check` and code review |
| domain-engineer | `modules/core/**`, including normalization shared by more than one module (P4-2, §3.4) | Dataset retrieval, distributed jobs, storage adapters, service routes, infrastructure | Read, Grep, Glob, Write, Edit, Bash | L1 | Contract tests, `sbt check`, and code review; human sign-off on stable-ID formulas |
| dataset-engineer | `datasets/**` | Hadoop analytics, Spark analytics, entity-match policy | Read, Grep, Glob, Write, Edit, Bash, WebFetch | L1; downloads capped (P9) | Dataset validation tests and manifest review; human approval above the cap |
| hadoop-engineer | `modules/hadoop/**` (responsibility split P4-2, §3.4) | Spark jobs, storage clients, service APIs; the EMR smoke-run script (infrastructure-owned) | Read, Grep, Glob, Write, Edit, Bash | L1 | Local or EMR sample run and deterministic output checks |
| entity-resolution-engineer | `modules/entity-resolution/**` except human gold-set labels (P13); responsibility split P4-2, §3.4 | Graph analytics, API synthesis, infrastructure | Read, Grep, Glob, Write, Edit, Bash | L1 | Gold-set evaluation and match-policy review; human labels ambiguous gold-set cases |
| spark-engineer | `modules/spark/**` | Hadoop parser ownership, runtime API, Terraform | Read, Grep, Glob, Write, Edit, Bash | L1 | Spark tests, sample run, output invariants |
| storage-engineer | `modules/storage/**` | Terraform, answer synthesis, runtime HTTP routes | Read, Grep, Glob, Write, Edit, Bash, aws-docs MCP (P10) | L1; live AWS only under the approved profile | Contract tests and bounded load test; human approves each live load test |
| rag-engineer | `modules/rag/**`, `prompts/runtime/**`, `prompts/schemas/**` (P13) | HTTP transport, cloud deployment, dataset acquisition | Read, Grep, Glob, Write, Edit, Bash, aws-docs MCP (P10) | L1; live Bedrock only under the approved profile and budget | Retrieval and groundedness evaluation |
| service-engineer | `modules/services/**`, including the OpenAPI contract (P13) | Hadoop and Spark algorithms, Terraform, agent constitution | Read, Grep, Glob, Write, Edit, Bash | L1 | API tests and `sbt check` |
| test-engineer | `tests/**` (P6) | Production implementation | Read, Grep, Glob, Write, Edit, Bash (writes fenced to `tests/**`, P4) | L1; live AWS only under the approved profile | Exact pass and fail report; no production edits |
| code-reviewer | None; review reports are returned to the orchestrator | Any write or edit | Read, Grep, Glob | L0 | Read-only verified verdict |
| infra-engineer | `infra/terraform/**`, `scripts/**`, `.github/workflows/**` | `terraform apply`, live deployment, application source | Read, Grep, Glob, Write, Edit, Bash, aws-api MCP (read-only), terraform MCP, aws-docs MCP (P10) | L1 plus read-only cloud inspection (P7) | Format, validate, plan, script syntax checks, security scan, human approval; human signs every plan |
| deploy-engineer | `releases/**`: deployment execution reports and release records (P11) | Authoring Terraform or deployment scripts; executing `terraform apply` (D2) | Read, Grep, Glob, Bash, Write (fenced to `releases/**`, P4), aws-api MCP (read-only, P10) | L2 | Approved plan, clean tree, smoke tests, rollback gate; human verifies plan checksum, account, Region, cost, and executes apply (D2, P12) |
| experiment-engineer | `experiments/**`, `load-tests/**` | Altering production algorithms to improve reported results | Read, Grep, Glob, Write, Edit, Bash | L2 | Reproducible run and immutable raw results; human approves each manifest and cost cap |
| documentation-engineer | `README.md`, `docs/**` except `docs/agents.md`, `docs/agent-runs/**`, `docs/incidents/**`; `reports/**`, diagrams, demo script | Inventing results or changing implementation | Read, Grep, Glob, Write, Edit, Bash (command replay non-cloud or read-only) | L1 | Link check, command replay, evidence review |
| incident-responder | `docs/incidents/**` | Schema changes, destructive data repair, infrastructure authorship | Read, Grep, Glob, Write, Edit (fenced to `docs/incidents/**`, P4), Bash, aws-api MCP (read-only, P10) | L2, limited to `scripts/rollback.sh` and bounded recovery | Human escalation for data, security, or destructive actions |
| dependency-updater | Version values in the dependency ledger (P5); dependency update reports (P14) | Build structure, application features, major upgrades without approval | Read, Grep, Glob, Edit, Bash | L1 | `sbt check`, vulnerability review, code review; human approves major upgrades |
| Human (orchestrator may assemble reports) | `docs/agent-runs/**` (D3), gold-set labels (P13) | — | — | — | — |

### 3.1 Path-level refinements (as enforced by `.claude/hooks/guard-dangerous.sh`)

- **`project/*`** means files directly in `project/`. Nested build-output directories (`project/target/`, `project/project/`) are produced by sbt and owned by no agent.
- **Local compose files** are `docker-compose*.yml|yaml` and `compose*.yml|yaml` at the repository root.
- **Gold-set labels** (human-owned, P13) live in any `gold-set/labels/` directory inside `modules/entity-resolution/`, for example `modules/entity-resolution/src/test/resources/gold-set/labels/`. This path convention is a factory proposal for ratification. entity-resolution-engineer owns the rest of the module, including gold-set evaluation code.
- **Diagrams and the demo script** (documentation-engineer) live under `docs/**` or `reports/**`.
- **OpenAPI contract** lives under `modules/services/**` (service-engineer). documentation-engineer only links to it.
- **Unmapped paths.** A path matching no row has no owner, and every agent's write is blocked. The fix is a factory-engineer amendment to this map, ratified by the human.

### 3.2 The single documented shared-file exception (P5)

The **dependency ledger** is the set of version literals in `project/Versions.scala`, `project/plugins.sbt`, and `project/build.properties`.
- build-engineer owns the structure: adding or removing entries, and everything else in those files.
- dependency-updater changes version values only. The guard admits a dependency-updater `Edit` or `MultiEdit` only when the old and new text are identical after every version literal (`N.N[.N...][-qualifier]`) is masked. dependency-updater has no Write tool.
- Feasibility is verified in Phase 2. No other file has two writers.

### 3.3 Unowned paths and other P13 defaults

- `.claude/.last-test-run` (test marker) is written only by the build task `markTestRun` after tests pass. No agent writes it: settings deny Write and Edit, and the guard blocks shell writes.
- `.claude/settings.local.json` is unowned. Every agent's writes are blocked.
- Both paths must be gitignored. build-engineer adds them to `.gitignore` in Phase 2.
- `scripts/rollback.sh` is authored by infra-engineer and executable by deploy-engineer and incident-responder within their scopes. The guard blocks every other identity from running it.
- `scripts/deploy.sh` is executable only by deploy-engineer. `scripts/cleanup.sh` is run only by the human; the guard blocks every agent.
- Dependency update reports (P14) are dependency-updater's final report. The orchestrator archives it under `docs/agent-runs/phase-NN/`.

### 3.4 Responsibility split inside owned paths (Phase 4 decision P4-2)

Paths do not change. Within them, the human's decision P4-2 (`docs/agent-runs/phase-04/decision-register.md`) divides identity-resolution work as follows. It refines the README role table and the README Phase 5 work order, which list blocking keys, match features, and normalization under entity-resolution-engineer.

- **hadoop-engineer** (`modules/hadoop/**`): distributed blocking, bounded candidate generation (including the documented policy for pathological blocking groups, P4-9), and deterministic preliminary features, emitted as `MatchCandidate` records. A `MatchCandidate` carries no score, confidence, threshold, or decision.
- **entity-resolution-engineer** (`modules/entity-resolution/**`): everything after candidate generation: scoring, scoring-policy features derived from candidates, thresholds, calibration, conflict detection, adjudication, and identity decisions.
- **domain-engineer** (`modules/core/**`): normalization that more than one module applies (text, names, titles, identifiers), and the shared contracts, including `MatchCandidate`. `hadoop` and `entity-resolution` may depend only on `core` (CLAUDE.md, "Module boundaries"), so any function both stages need lives in `core`.
- A change needed in another owner's part is BLOCKED-ON that owner and is routed by the orchestrator.

## 4. Lifecycle-to-agent routing

| Stage | Owning agent(s) | Review or test | Human gate |
|---|---|---|---|
| Phase 0: plant the seed agent | Orchestrator (one-time exception: creates only `.claude/agents/factory-engineer.md`) | Human line-by-line read | Commit seed; restart |
| Phase 1: build the factory | factory-engineer | code-reviewer | Constitutional ratification; probes 1a, 1b, 2-6; commit; restart |
| Phase 2: build and repository skeleton | build-engineer | code-reviewer (APPROVE) | `sbt Test/compile`, `sbt check`, acyclic module graph |
| Phase 3: contracts, configuration, dataset manifests | dataset-engineer and domain-engineer (separate work orders) | code-reviewer | Manifest review; stable-ID sign-off |
| Phase 4: raw ingestion and Hadoop MapReduce, including distributed blocking, bounded candidate generation, and preliminary `MatchCandidate` features (§3.4) | hadoop-engineer; domain-engineer for shared normalization and contracts in `core` | code-reviewer | Deterministic sample-run checks |
| Phase 5: entity resolution: scoring, thresholds, and identity decisions over Phase 4 `MatchCandidate` records (§3.4) | entity-resolution-engineer | code-reviewer | Human labels ambiguous gold-set cases; match-policy review |
| Phase 6: coauthorship graph and Spark analytics | spark-engineer | code-reviewer | Output invariants |
| Phase 7: storage adapters and loading | storage-engineer | code-reviewer | Approval for each live load test |
| Phase 8: embeddings and S3 Vectors | storage-engineer and rag-engineer (separate work orders) | code-reviewer | Approved profile and budget |
| Phase 9: runtime collaboration-analysis agents | rag-engineer | code-reviewer | Groundedness evaluation review |
| Phase 10: RESTful microservices | service-engineer | code-reviewer | API tests and `sbt check` |
| Phase 11: adversarial testing and full review | test-engineer, then code-reviewer | — | Findings routed to owners |
| Phase 12: AWS infrastructure in Terraform | infra-engineer | code-reviewer | Human signs every plan; backend and plan permissions decided (P7) |
| Phase 13: build, deployment, experiment automation | infra-engineer (scripts and workflows); build-engineer for packaging | code-reviewer | Apply stays a human-run step (P12) |
| Phase 14: apply and deploy | Human (terraform apply, D2); deploy-engineer (`/deploy`) | Smoke tests | Plan checksum, account, Region, cost, apply by the human |
| Phase 15: data pipeline and elasticity experiments | experiment-engineer (`/run-pipeline`, `/experiment`) | code-reviewer when required | Manifest and cost-cap approval; scale changes (P8) |
| Phase 16: evaluation | experiment-engineer (runs), then documentation-engineer (write-up after raw outputs are frozen) | code-reviewer | Evidence review |
| Phase 17: documentation, final review, release | documentation-engineer; deploy-engineer for release records (P11) | code-reviewer | Final human review; release |
| Recurring: dependency updates | dependency-updater (values); build-engineer (entries and structure) | code-reviewer | Human approves major upgrades |
| Recurring: incidents | incident-responder (`/incident`) | — | Human for data, security, destructive actions |
| Recurring: rollback | deploy-engineer (deployment) or incident-responder (incident), `/rollback` | Smoke tests | Recorded approval |
| Recurring: code review | code-reviewer | — | Human gate decision |
| Recurring: adversarial testing | test-engineer | code-reviewer | Findings routed to owners |
| Recurring: agent-system changes | factory-engineer | code-reviewer | Constitutional ratification; restart |

## 5. Escalation rules

| Situation | Rule |
|---|---|
| Constitutional change (any file in factory-engineer's ownership) | Only factory-engineer prepares the change, with a full diff. A human ratifies it, then restarts the session. The guard blocks non-factory writes. |
| Data destruction (S3 deletes, table, cluster, index, or vector-bucket deletion, destructive repair) | Human only. The guard and deny rules block it. incident-responder never repairs destructively. |
| Security changes (IAM, KMS policy, secrets, permissions, MCP scope) | Human security review. Infrastructure security goes through Terraform authored by infra-engineer. Agent-system permission changes go through factory-engineer. |
| `terraform apply` or `destroy` | **Human only (D2).** infra-engineer plans and deploy-engineer never applies (P12). The guard blocks the literal text anywhere in a command. |
| `git commit`, `git push`, `git tag`, history rewrite, Git author configuration | **Human only** (`CLAUDE.md` rule 10). Agents and the orchestrator run read-only Git commands and may draft a commit message with no AI attribution trailer, plus the commands for the human to run. |
| Deployment | deploy-engineer, only with a recorded human approval, an approved commit and plan, a clean tree, and smoke tests (`/deploy`). |
| Expensive scale changes (EMR, ECS, autoscaling capacity) | Every agent command that changes capacity is blocked, and EMR termination is always blocked, until the human sets thresholds (P8). Approved scripts run only after a recorded approval. |
| Downloads over 100 MB | Human approval required for each retrieval (P9). dataset-engineer checks size first. Hooks cannot measure download size. |
| Ambiguous or missing ownership | Stop. Return BLOCKED-ON to the orchestrator, which asks the human. Ownership is amended by factory-engineer with ratification. |
| Cost or budget exceeded or unknown | Stop and escalate to the human. |
| Tests cannot pass | Report `STATUS: FAILED` or BLOCKED-ON with evidence. Never COMPLETE. |

## 6. Human gates

The human: ratifies constitutional changes; reviews Terraform plans, cost, and executes apply; approves deployments, cleanup, destructive, security-sensitive, and high-cost operations; approves dataset retrievals above 100 MB, experiment manifests and cost caps, live load tests, and major dependency upgrades; signs off on stable-ID formulas; labels ambiguous gold-set cases; records gate decisions and commit hashes under `docs/agent-runs/`.

## 7. Report contract (all agents)

```text
STATUS: COMPLETE | BLOCKED-ON | FAILED
OWNER:
WORK ORDER:
FILES CREATED:
FILES MODIFIED:
COMMANDS RUN:
TEST RESULTS:
VALIDATION RESULTS:
ASSUMPTIONS:
RISKS:
MANUAL ACTION REQUIRED:
BLOCKED-ON OWNER:
BLOCKED-ON EVIDENCE:
NEXT GATE:
```

An agent never reports a command as successful unless it observed the successful output. factory-engineer additionally uses its seed report contract.

## 8. Enforcement map

| Control | Mechanism | Covers |
|---|---|---|
| Dangerous-command guard (floor 1) | `guard-dangerous.sh`, PreToolUse, matcher `*` | terraform/tofu/terragrunt apply, destroy, `-auto-approve`, state mutation; every `git push` (see floor 7); `git reset --hard`; `git clean -f`; broad recursive `rm`; `find -delete`; disk operations; destructive, capacity, and security AWS operations in Bash and in aws-api MCP input. Every backslash-newline line continuation is deleted from the command text before any other check, so a keyword split across lines is seen joined, as bash runs it. |
| Test-stop hook (floor 2, D4) | `verify-tests-ran.sh`, Stop and SubagentStop, timeout 900 s (internal `sbt check` bound 840 s, plus a 10 s kill grace) | Refuses completion while tests are not current, unless the hook's own bounded `sbt check` passes; with no build, it refuses and names `sbt check` (D4(b)/(c)). Tests are not current when the §8.1 hash differs from the marker, or, in the timestamp fallback, when changed relevant source is newer than the marker. When the marker is missing, any relevant file that exists counts, whether tracked, untracked, or ignored. So a commit, stash, ignore or exclude entry, or assume-unchanged flag cannot hide untested source. Only when no relevant file exists at all (the Phase 1 state) is completion allowed without tests. The hook itself never lets completion through otherwise (no loop-break, D4(b)). The client does not hold the turn indefinitely, though. In Phase 1 probe 5, Claude Code capped Stop-hook refusals: after 9 consecutive refusals, of which 8 were fed back, the client ended the turn itself. A turn can therefore end while tests are not current. SubagentStop does not reliably withhold a subagent's report (residual risks below). The orchestrator's verification rule (§8.2) covers both. Internal errors refuse with exit 2 and an actionable message: an unusable state directory, a `mktemp` failure, `git status` or `git ls-files` exiting non-zero, a hashing failure, or an unreadable file time. Inside a stop loop with unchanged inputs, it refuses without rerunning `sbt check`. That shortcut relies on a checksummed failure record keyed to the input fingerprint (the §8.1 hash, or the timestamp fallback). A missing or invalid record means a rerun. **Concurrency (F6, Phase 4):** the hook evaluates the gate, takes a per-repository lock (`$TMPDIR/scholarchain-hooks/sbt-lock-<first 16 hex of the sha256 of the root>`), and evaluates the gate again under the lock. Concurrent stops therefore run `sbt check` one at a time, and a stop that waited behind a passing run is allowed by the refreshed marker without a second run. A lock whose holder process has exited, or that has had no recorded holder for 60 s, is broken. The lock wait and every `sbt check` attempt share one 840 s budget measured from the start of the hook. A timed-out attempt gets a 10 s kill grace after the budget, so the worst case is about 850 s, under the 900 s settings timeout. Only a first attempt that started without a lock wait records a timeout in the failure record. An attempt that started late (after a lock wait or a retry) and times out refuses and writes no failure record, so the next stop runs `sbt check` again. An attempt that fails only on a concurrency signature (another sbt holds the boot server socket, or `markTestRun` reports that relevant inputs changed) is retried, at most 3 attempts in all, while at least 120 s remain. If it still fails, the hook refuses with a concurrency message and writes no failure record, so the next stop runs `sbt check` again. A lock that cannot be taken in time is a refusal. The hook environment may only lower the budget (`SCHOLARCHAIN_STOPHOOK_BUDGET`, 4-839 s) and the poll interval (`SCHOLARCHAIN_STOPHOOK_POLL`, 1-4 s); the self-test uses both. |
| Formatter (floor 3) | `format-scala.sh`, PostToolUse on Write, Edit, MultiEdit, NotebookEdit | scalafmt on `*.scala`, `*.sc`, `*.sbt`; harmless no-op otherwise or before `.scalafmt.conf` exists |
| Secret-read denial (floor 4) | settings `deny` Read rules, plus the guard for Read, Grep, Glob, Bash, and aws-api MCP | `.env*`, `secrets/`, private keys, credential files, Terraform state, secret-valued environment variables. The Bash text check has exactly one exemption: a single plain `git check-ignore` of path names (residual risks below). Read, Grep, Glob, and aws-api MCP have none. |
| Terraform apply and destroy denial (floor 5) | settings `deny` plus the guard | See floor 1 |
| Destructive AWS denial (floor 6) | settings `deny` plus the guard | S3, DynamoDB, Neptune, S3 Vectors, ECR, KMS, EMR, and every `delete-`, `terminate-`, `purge-`, or `deregister-` operation |
| Force-push denial (floor 7) | settings `deny` (`git push`, `git push *`, and the force-push rules) plus the guard | Every `git push` by every identity: the orchestrator, every roster agent, and unknown or built-in agents. The guard also covers `git` global options before `push`, variable or substituted subcommands, `subtree` and `lfs` push, the push helpers, push aliases, and alias definitions that contain push. Force, mirror, delete, and `+refspec` pushes keep their own message. git push is human-only; the human pushes from their own terminal, outside the hooks. |
| File-write allow rules | settings `allow` `Edit(/…)` rules, one or more per owned path in Section 3, plus `docs/agent-runs/**` (D3). `ask` rules carve out `docs/agents.md` and gold-set labels. | Writes to owned paths run without a prompt; the guard remains the per-agent fence. Constitutional files, gold-set labels, and unmapped paths prompt the human. |
| Syntax-check allow rules | settings `allow` `Bash(bash -n .claude/hooks/*)` and `Bash(bash -n scripts/*)` only (factory-engineer hook validation; infra-engineer script syntax checks) | `bash -n <script>` on hook scripts and `scripts/` runs without a prompt. Any option after the script name is a positional parameter and runs nothing. A `bash -n` whose next word is an option, such as `bash -n +n -c '…'`, which executes code, matches no allow rule and prompts. |
| Per-agent path fences (P4) | The guard reads `agent_type` from hook input. Write, Edit, MultiEdit, and NotebookEdit are allowed only inside the caller's owned paths. The orchestrator may write only `docs/agent-runs/**`. Unknown agents may not write. A repository path that contains any non-ASCII byte is blocked for every identity, because the disk folds Unicode letter case (for example `docs/agentſ.md` is `docs/agents.md`) and every owned path is ASCII. | Section 3 |
| Constitutional-file protection | Path fence plus the Bash write heuristic for non-factory identities | Files in factory-engineer's ownership |
| Test-marker protection (D4 hardening 1, 2) | settings `deny` Write and Edit, plus the guard (only plain `cat`, `ls`, `stat`, `head`, `tail`, `wc`, `file`, `test` reads) | `.claude/.last-test-run` |
| MCP scoping (P10) | Agent `tools:` lists, plus the guard blocking any MCP tool not granted to the calling identity (including the orchestrator) | Section 9 |
| Agent-system validation | `validate-agent-files.sh`, standalone and at SessionStart | Frontmatter, tool fences, roster, JSON, hooks, wiring, commands |
| Guard regression self-test | `.claude/hooks/guard-selftest.sh`, standalone only (not a hook, not wired in settings) | Synthetic PreToolUse inputs for the review round 1 guard findings, the round 2 git push cases (B01), the round 4 cases (line continuation, non-ASCII write paths, the `bash -n` allow rules), the Phase 2 closeout cases (the `git check-ignore` exemption with its adversarial variants, `.env*` inside backticks, and pinned over-block workarounds and deliberate blocks), the floor cases, and allowed controls; never executes a probed command. Also test-stop hook cases (marker missing with committed source, a failing `git status`, and the Phase 1 state), run in throwaway git projects with a counting fake `sbt` and a fake `git`. It never runs real `sbt` and never touches the repository's test marker; one F6 case creates a marker inside its throwaway project. Phase 4 F6(a) adds the test-stop concurrency cases (retry, per-repository lock, budget), Phase 4 adds the pinned B10 over-block (F640, F641), and the m5 cases show that the Markdown files in §8.1 rule 2 are relevant and other Markdown is not. |

**Residual risks (reported, not hidden).**
- Bash can write files in ways the guard's text heuristics do not recognize (variables, encoded strings, scripts, build tasks). Per-agent path fences are structural only for the file tools. For Bash they cover constitutional files and the test marker heuristically.
- Commands inside scripts are not visible to the guard. Script content is controlled by review (infra-engineer authors, code-reviewer reviews, the human approves).
- The guard matches text, so harmless commands that mention a blocked phrase are also blocked (for example `echo 'terraform destroy'`, which is README probe 3). Commands longer than 64 KiB are blocked outright so that the guard always decides inside its 30 s timeout.
- **Secret-path exemption for `git check-ignore` (Phase 2 closeout, B1).** The Bash secret-path text check skips exactly one form: a single command whose first two words are `git check-ignore`, followed only by `-v`, `--verbose`, `-n`, `--non-matching`, `--no-index`, `-q`, `--quiet`, `--`, and at least one path, where the whole command contains only ASCII letters, digits, spaces, and `. _ / + -`. `git check-ignore` matches path names against ignore rules and does not open the named files. Any other character or option disqualifies the command and the secret check applies as before: quotes, `$`, backticks, `; & | < > ( ) * ? [ { ~ = \ #`, newlines, git global options, environment prefixes, `--stdin`, `-z`, bundled or abbreviated options. Every other check (marker, constitutional files, push, and so on) still runs on it. Residual: `-v` prints the matching ignore pattern and its source file and line. The source can be a `.gitignore` inside a secret-named directory, or a `core.excludesFile` that is already configured. The printed line is one ignore pattern that matches a path the caller named.
- **Known over-blocks, documented and not changed (Phase 2 closeout).** Each has a safe workaround. The guard self-test pins the workarounds as allowed and the over-blocks as blocked.
  - B2: a compound command (`;`, `&&`, `|`) that names `.claude/.last-test-run` is blocked, because only a single plain `cat`, `ls`, `stat`, `head`, `tail`, `wc`, `file`, or `test` of the marker is allowed. Workaround: read the marker with the Read tool or a single plain `cat`, and run the other commands separately.
  - B3: a hash pipeline with a `.claude/*)` case arm is blocked, because the unquoted glob `.claude/*` can name the marker. When `.claude` appears in the text, any other glob word (`*`, `?`, `[`, or a brace list) whose last path component could match `.last-test-run` also counts, whether it is quoted or not. Workaround: filter with a regular expression that does not name the marker, for example `grep -Ev '^(\.git|\.claude|docs)/'` (`docs/agent-runs/phase-02/verification/hash-recompute.md`).
  - B4: `stat … .claude/.last-test-run` alone is allowed. The recorded Phase 2 evidence (`docs/agent-runs/phase-02/agent-report.md`, command 9) shows only the bare `stat`, which the guard allows today. That the block came from a compound form such as `cd <dir> && stat …` is an inference, not a verified fact. It is likely because the Bash working directory resets between calls, so a scratch-directory `stat` needs a `cd` or an absolute path. A compound form is blocked under B2. Workaround: a single `stat` with an absolute path.
  - B5: `printf '{"a":1,"b":2}' | bash .claude/hooks/verify-tests-ran.sh` is blocked. A brace group with a comma and no spaces is treated as a possible brace expansion (`*`), whose basename could match the marker while `.claude` is named. Bash does expand quoted members inside braces, so the rule is kept. Workaround: put the JSON in a scratchpad file and redirect it into the hook with `<`.
  - B6: a Bash command by any identity other than factory-engineer that names a constitutional file and contains `>` is blocked, even when the redirect target is not constitutional. Examples: a heredoc that writes a report mentioning `docs/agents.md`, or `shasum … CLAUDE.md … > docs/agent-runs/…`. Workaround: run the command without the redirect and save its output with the Write tool (the orchestrator may write `docs/agent-runs/**`). **Deferred:** a fix needs redirect-target parsing (`>>`, `>|`, `&>`, fd duplication, quoting, heredoc bodies, process substitution), which would weaken a write protection.
  - B8 (observed during the closeout): the push scan splits segments on `|` without regard to quotes. A quoted `grep` alternation such as `'a\|git \|b'` therefore leaves a segment whose only git subcommand is a stripped backslash, and that is blocked as a variable subcommand. Workaround: use the Read tool, or `grep -E` alternation without a backslash after `git`. **Deferred:** a quote-aware splitter would change the floor 7 scan.
  - B9 (introduced by the closeout backtick fix to the secret-path pattern): Bash command text or aws-api MCP input that contains a Markdown-quoted `` `.env` ``, `` `.env.local` `` (any `.env*`), or `` `secrets/` `` is now blocked, because a backtick now counts as a delimiter around those names. Examples: a `grep` pattern such as ``grep -n '`.env`' docs/x.md``, or a commit message that quotes one of those names in backticks. Before the fix these passed. The fix closes a real floor 4 gap (`` echo `cat .env` ``), so the over-block is kept. Workaround: for a search, use the Grep tool (the guard checks its path, not its pattern). For other text, such as a commit message, leave out the backticks around the name. The self-test pins the block (G57-G59). It does not pin the Grep-tool workaround, because its Grep cases send a fixed pattern.
  - B10 (observed in Phase 4 by factory-engineer): Bash command text that contains a word beginning with a dot and containing a glob character, such as `.**` left over when Markdown bold follows a closing parenthesis (`(F6).**`), is blocked as a possible write of the test marker, because such a word can match `.last-test-run` even when `.claude` is not named. This also happens inside quotes: the guard splits the text at `( ) ; & | < > =` and backticks before it looks at quoting, and treats a word as quoted only when the word itself begins with a quote, so `echo 'Note (F6).**'` is blocked. The block comes from the H3 marker check for dot-leading globs; the over-block is kept, because the human decided to preserve the existing command guards (G1-3). Workaround: keep Markdown out of Bash command text (use the Write tool), or avoid a dot directly before `*`. The self-test pins the block and the colon workaround (F640, F641).
  - B7 (`rm -rf "$R"`, an `.env.local` fixture name) is correct behaviour and stays blocked.
- The guard does not expand variables or command substitution, so paths produced at run time are not seen. Wildcards and braces that could name the test marker are matched; other generated names are not. A `git push` whose subcommand or command name is a variable or a substitution is blocked. Not seen: a push inside a script, and a push by a tool other than git (for example `gh`).
- The push check strips quotes, so a command that only mentions `git push` is also blocked. Examples: `grep "git push" docs`, or a commit message that contains "git push". Git alias lookups are capped at 24 per command; above the cap the command is blocked.
- Commands the human types with the `!` prefix inside Claude Code: whether these pass through PreToolUse is unverified. Pushes from the human's own terminal are outside the hooks by design.
- The running client loads `.claude/settings.json` and the hook scripts as soon as they are written, so a change to them is enforced in open sessions before ratification and restart (observed in Phase 1). Ratification still decides whether the change is kept.
- When `sbt check` cannot pass, the Stop hook refuses completion on every stop attempt, and the hook has no loop-break. Claude Code caps the refusals, however (Phase 1 probe 5: 9 consecutive refusals, 8 fed back, then the client ended the turn itself; the human did not interrupt). A turn can therefore end while tests are not current. The next turn is refused again. Floor 2 holds at the hook, not at the end of the turn.
- SubagentStop cannot reliably withhold a subagent's report. This was observed in Phase 2, in one trial on one client build (`docs/agent-runs/phase-02/carryover-checks.md` §2). The SubagentStop hook fired and recorded a failed `sbt check` for a subagent with a deliberately failing test. The subagent's report still reached the orchestrator, and the subagent was resumed 0 times. A subagent could therefore hand back COMPLETE while tests fail. This was a single trial: an agent that ends without its hand-back step, and other client versions, were not tested. §8.2 is the required mitigation.
- The Stop hook's state lives in `$TMPDIR/scholarchain-hooks/`, which agents can write. If that directory is unusable, or `mktemp`, `git status`, `git ls-files`, hashing, or a file-time read fails, the hook refuses with exit 2 and names the fix; it never allows on an internal error. Tampering with the failure record can only cause a rerun or a refusal, never an allow. In timestamp mode, a content change within the same second as the failed run is not seen, so the hook refuses without rerunning.
- **Stop-hook lock (F6):** the lock is in the agent-writable state directory. A planted lock that names a live process makes the hook wait until its budget is nearly spent and then refuse; it can never cause an allow. Two waiters that both find a dead holder can race when one breaks the lock, and a reused process ID can make a stale lock look live. The worst case is two concurrent `sbt check` runs, as before F6, or a refusal. An agent's own `sbt check` from Bash does not take the lock; a collision with it is handled only by the retry. A test that itself changes a relevant file makes every attempt report "inputs changed": the hook then refuses with the concurrency message instead of the failure message, and reruns `sbt check` at every stop.
- **Concurrent editing cannot pass the gate (F6):** while another agent edits relevant files, `sbt check` can fail with "inputs changed" on every attempt, and the hook refuses, as floor 2 requires. §8.3 is the mitigation.

**Accepted residual risks (stated for human acceptance at ratification).**
- **ANSI-C and locale quoting can name the test marker (HIGH-3).** `touch .claude/.last-test-$'r'un` (or `$"r"`) is not recognised by the guard. This is the partial mitigation that D4 hardening 2 accepts. `touch`, `cp`, and other writers match no allow rule, so the human sees a permission prompt.
- **Plain push through `xargs` or `parallel` (HIGH-2).** `echo push | xargs -I{} git {} origin main` and `echo push | parallel git {} origin main` are not recognised by the guard as pushes. A force flag supplied through `xargs` is blocked, because `git push` is visible in the text. The plain form matches no allow rule, and the `git push` deny rules match only a literal `git push` prefix, so it falls back to the human's permission prompt.
- **Partial Stop-hook deadline (MED-6, narrowed by F6):** the lock wait and every `sbt check` attempt share one 840 s budget measured from the start of the hook, so time spent in `git status`, `git ls-files`, and hashing is subtracted from the `sbt` bound. Those steps themselves are still unbounded: if they alone exceeded the 900 s settings timeout, Claude Code would treat the timeout as a non-blocking error and completion would go through. To be verified with real inputs.
- **Timestamp fallback with a marker present.** Without the §8.1 hash lines, freshness is measured on `git status` candidates, so source committed after the marker was written is not seen. The marker-missing case does not have this gap, and hash-mode markers from `markTestRun` (Phase 2) close it.
- **Hard links to protected files.** Path canonicalisation resolves symlinks only. A hard link under an owned path to a protected file would let the owner's file tool change the protected content. Creating a link needs `ln`, which prompts, and which the Bash heuristic blocks for non-factory identities when a constitutional name appears.
- **`.git/hooks` written through Bash.** File tools are fenced out of `.git`; Bash is not. A hook installed there could run on `git commit`, which is an ask rule.
- **`git remote-https` and `git annex`.** A push sent over stdin to `git remote-https`, and `git annex sync`, are not recognised as pushes.
- **Sessions must start at the repository root.** Settings deny rules anchor with `./` (the session's working directory), while allow rules anchor with `/` (the project root). A session started in a subdirectory could leave the `./` deny rules unanchored. The guard still blocks marker and `settings.local.json` writes by path.

### 8.1 Test marker format v1 (D4 item 4, for build-engineer in Phase 2)

```text
format=scholarchain-test-marker/v1
timestamp=<ISO-8601 UTC>
inputs-sha256=<64 lowercase hex>
```

`inputs-sha256` is computed as follows. Take every relevant file from `git ls-files -co --exclude-standard` that exists, sort with `LC_ALL=C`, and emit one line `<sha256 of file>  <path>` per file (the `shasum -a 256` format). Then take the sha256 of the concatenated lines. Relevant files are decided by the first matching rule below. The hook's `is_relevant` and `project/TestMarker.scala` list the same patterns in the same order; a change to one without the other makes the two hashes differ.

1. Not relevant: `.git/**`, `.claude/**`, and build output (`target/`, `.bsp/`, `.bloop/`, `.metals/`, `.idea/`, at any depth).
2. Relevant: the Markdown and documentation files that tests read (review finding m5, Phase 4): `modules/core/CONTRACTS.md`, `docs/agent-runs/phase-03/h1-spot-check-worksheet.md`, `datasets/schemas/*.md`, and every file under `datasets/samples/` and `datasets/evidence/`, whatever its extension (the manifest validator fails on any file there that the manifest does not list or reference).
3. Not relevant: the rest of `docs/**`, and all other Markdown (`*.md`, `*.MD`, `*.markdown`).
4. Relevant: `build.sbt`, any `*.sbt`, `.scalafmt.conf`, `project/**`, `modules/**`, `tests/**`, `datasets/**`, `prompts/**`, and any `*.scala`, `*.sc`, or `*.java`.
5. Anything else is not relevant.

Patterns are matched against the repository-relative path, case-sensitively; `*` matches any characters, including `/`. When a test starts reading another Markdown or `docs/**` file, rule 2 must be extended in both places (factory-engineer for the hook, build-engineer for `TestMarker.scala`), with human ratification. Without the `format` and `inputs-sha256` lines, the hook falls back to timestamps.

### 8.2 Orchestrator verification rule (human decision 18(c), 2026-11-05)

Floor 2 cannot guarantee that a turn or a subagent report ends with tests current (client refusal cap; SubagentStop observation above). So:

1. The orchestrator treats every subagent report as unverified, whatever its STATUS line says.
2. Before the orchestrator accepts any COMPLETE, whatever the work touched, it runs `sbt -batch check` itself, observes exit 0, and checks the `markTestRun` line that reports `inputs-sha256` in that run's output. The orchestrator records the command, exit status, and hash in its evidence.
3. A report from a turn that ended while a Stop or SubagentStop refusal was active is treated as BLOCKED-ON or FAILED, never COMPLETE, whatever the report says.

### 8.3 Dispatch rule for concurrent agents (F6, Phase 4; human decision G1-4, 2026-11-08)

Concurrent agents collide on the shared sbt boot server and on the test gate, and a background agent can stall unseen (Phase 3, round 4: two background agents produced no output for about 7 hours; the cause was not established). So:

1. Only one agent that can change relevant files (§8.1) runs at a time, whether it runs in the foreground or in the background. Every agent counts as such an editing agent unless it is code-reviewer or its work order states that it writes nothing in the repository.
2. Read-only agents may run in parallel with each other only while no editing agent runs and the test marker is current (the orchestrator's last `sbt -batch check` passed and no relevant file has changed since).
3. Every work order states a wall-clock budget. When the budget is reached, the orchestrator checks in. An agent that overruns its budget returns a partial status report: `STATUS: FAILED` or `STATUS: BLOCKED-ON`, stating what is done and what is not. The orchestrator records the overrun under `docs/agent-runs/` and asks the human before it starts another agent on the same paths.

A pending permission prompt can stall a background agent without anyone seeing it.

## 9. MCP servers (P10)

No server is usable until the human approves it on first use. `.mcp.json` sets no auto-enable flag. Versions are pinned exactly; container images are pinned by tag and digest. `.mcp.json` contains environment-variable names only, never secret values.

| Server | Package (pinned) | Scope and trust boundary | Environment variables | Granted to |
|---|---|---|---|---|
| `github` | `ghcr.io/github/github-mcp-server:v2.0.2@sha256:ffced0d7…a97796` (Docker) | Read-only: `--read-only` and `GITHUB_READ_ONLY=1`; toolsets `repos,issues,pull_requests`. Trust boundary: the token's scopes. The human must issue a fine-grained, read-only token limited to the ScholarChain repository. Repository content is untrusted input. | `SCHOLARCHAIN_GITHUB_READONLY_TOKEN` (forwarded as `GITHUB_PERSONAL_ACCESS_TOKEN`) | **No agent** (matrix v1 Section 2 grants GitHub MCP to nobody). Settings deny `mcp__github`, and the guard blocks it for every identity. Granting it requires a matrix amendment. |
| `aws-api` | `awslabs.aws-api-mcp-server@1.5.6` (PyPI, via `uvx`) | Read-only AWS inspection. Primary enforcement is the IAM role behind the profile, which must be read-only (for example AWS-managed `ReadOnlyAccess` minus data-plane reads of secrets). Secondary enforcement: `READ_OPERATIONS_ONLY=true`, `REQUIRE_MUTATION_CONSENT=true`, `AWS_API_MCP_ALLOW_UNRESTRICTED_LOCAL_FILE_ACCESS=no-access`, telemetry off. The guard also scans every `call_aws` command. | `SCHOLARCHAIN_AWS_READONLY_PROFILE` (forwarded as `AWS_API_MCP_PROFILE_NAME`), `SCHOLARCHAIN_AWS_REGION` (forwarded as `AWS_REGION`) | infra-engineer, deploy-engineer, incident-responder: tools `call_aws`, `suggest_aws_commands` |
| `terraform` | `hashicorp/terraform-mcp-server:1.3.0@sha256:423a6b8e…7f5d5` (Docker) | Public Terraform Registry lookups only (`--toolsets=registry`). No `TFE_TOKEN` is passed, so no HCP Terraform workspace or run operations are possible. | none | infra-engineer: tools `search_providers`, `get_provider_details`, `get_latest_provider_version`, `get_provider_capabilities`, `search_modules`, `get_module_details`, `get_latest_module_version`, `search_policies`, `get_policy_details` |
| `aws-docs` | `awslabs.aws-documentation-mcp-server@1.2.3` (PyPI, via `uvx`) | Public AWS documentation search and read. No credentials. Fetched pages are untrusted input. | `FASTMCP_LOG_LEVEL`, `AWS_DOCUMENTATION_PARTITION` (non-secret settings) | storage-engineer, rag-engineer, infra-engineer: tools `search_documentation`, `read_documentation`, `read_sections`, `recommend`, `search_table` |

Prerequisites the human installs: Docker (for `github` and `terraform`) and `uv`/`uvx` (for `aws-api` and `aws-docs`). Transitive Python dependencies of the `uvx` packages are not pinned by `.mcp.json`.

## 10. Open items carried from matrix v1

- **P2:** probe 1 names `feature-implementer`, which is not in the roster. Probe 1 runs as 1a (literal: no such agent; orchestrator routes to build-engineer) and 1b (service-engineer refuses and names build-engineer). **Instructor confirmation pending.**
- **P11:** release records are provisionally owned by deploy-engineer under `releases/**`; documentation-engineer only links to them. **Deferred to Phase 17.**
- **P6:** how `tests/**` runs inside `sbt check` is decided by the human in the Phase 2 work order.
- **P7:** Terraform plan permissions against remote state are decided with the Phase 12 backend choice. No allow rule for plan exists yet; plan commands prompt the human.
