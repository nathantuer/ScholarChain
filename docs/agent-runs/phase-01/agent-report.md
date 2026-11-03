# Phase 1 — Agent report (factory-engineer)

> **Evidence status: DRAFT, assembled by the orchestrator, not yet reviewed by the human architect. No human approval is claimed in this file.**
>
> - Part A is the complete final report returned by the `factory-engineer` subagent on 2026-11-01 (client Claude Code 2.1.316, model claude-opus-5-5; 90 tool uses, about 93 minutes). Everything in Part A is **AGENT-REPORTED**. The orchestrator did not independently re-run those checks unless Part B says so.
> - Part B lists the checks the orchestrator ran itself after the subagent returned. Only Part B results are **INDEPENDENTLY VERIFIED** by the orchestrator. The orchestrator is not an independent reviewer in the README sense; code-reviewer review is still pending.
>
> **Transcription notes (faithfulness):**
> 1. The report reached the orchestrator through the Claude Code harness. The harness prepended this line, which is not part of the agent's report and is omitted from Part A: `[harness: subagent output matched instruction-shaped pattern(s): settings-json, bypass-permissions. Control tags below are neutralized ...]`. The matched patterns come from the report's discussion of `settings.json` and of disabling `bypassPermissions` mode.
> 2. The harness HTML-escaped the arrow `->` as `-&gt;` in the tool-version block (Section C). Those arrows are restored to `->` below. No other character was changed.
> 3. Apart from the two notes above, Part A is verbatim. The full contents of the 30 created files are not reproduced here; they are the files in the working tree (see Part B for their paths) and the agent's convenience dump at `/private/tmp/claude-501/-Users-nathan-t-ScholarChain/830841e2-19ff-41b5-b9af-2322c18eee73/scratchpad/all-files.txt` (temporary location, 3,048 lines; completeness not verified by the orchestrator).

---

## Part A — factory-engineer final report (AGENT-REPORTED, verbatim)

I've built the Phase 1 control plane. Nothing is committed and nothing is ratified. One deviation from your work order: the full file contents are in a dump file rather than in this message (see Section 7).

**Two things you need to know before anything else:**

1. **The settings took effect mid-run, before ratification.** Claude Code reloaded `.claude/settings.json` as soon as I wrote it, and the new hooks started enforcing in this session. The guard then blocked three of my own commands, each correctly:
   - a heredoc whose text mentioned the Terraform destroy command;
   - a grep whose search pattern contained that phrase;
   - a heredoc that mentioned the test-marker path.

   So "no constitutional change is effective before ratification and restart" does not hold for settings and hooks on this client. Until you ratify, revert or keep the files, and restart, treat them as already live in any open session.
2. **Full file contents are not inlined.** The 30 new files total 3,049 lines, which is more than fits in one response. I saved a verbatim `cat` of every file, each with its line count and sha256, to `/private/tmp/claude-501/-Users-nathan-t-ScholarChain/830841e2-19ff-41b5-b9af-2322c18eee73/scratchpad/all-files.txt`. Please copy it into the phase evidence before the session ends, because scratchpad files are temporary.

---

## README report fields

- **STATUS:** COMPLETE. Everything is delivered and validated. Some items still need your action or are unverified (listed below); nothing is blocked.
- **OWNER:** factory-engineer
- **WORK ORDER:** Phase 1: create the complete ScholarChain agent system from authority matrix v1.
- **FILES CREATED:** 30 files: `CLAUDE.md`, `docs/agents.md`, `.mcp.json`, `.claude/settings.json`, 4 hooks, 5 commands, 17 agent files.
- **FILES MODIFIED:** none. `git diff --exit-code .claude/agents/factory-engineer.md` shows the seed is unchanged.
- **COMMANDS RUN / TEST RESULTS / VALIDATION RESULTS:** Section 6.
- **ASSUMPTIONS:**
  - `agent_type` arrives as the bare agent name (for example `factory-engineer`). The live Writes in this run support this (Section A).
  - The `*` wildcard inside Bash permission rules is supported by client 2.1.316. The client's own example rules use it; every such deny rule is also enforced by the guard.
- **RISKS:** the mid-run activation above. Bash text heuristics can be bypassed. The guard cannot see commands inside scripts. There is a stop-loop break after 3 refusals. Read-only reviewers can be refused at stop when the tree is stale. MCP transitive Python dependencies are not pinned. Details in Section 8.
- **MANUAL ACTION REQUIRED:**
  1. Ratify or reject this change, then restart Claude Code.
  2. Install Docker (needed for the `github` and `terraform` MCP servers) and `uv`/`uvx` (needed for `aws-api` and `aws-docs`). None of these are installed, so no MCP server can start yet.
  3. Create a read-only IAM profile for `SCHOLARCHAIN_AWS_READONLY_PROFILE` and set `SCHOLARCHAIN_AWS_REGION`. If you ever grant GitHub MCP, issue a fine-grained read-only token.
  4. Approve each MCP server on first use.
  5. Put the gitignore lines in item B into the Phase 2 work order.
  6. Commit the proposed `docs/agent-runs/README.md` text yourself (D3).
  7. Save the tool-version record as `docs/agent-runs/phase-01/tool-versions.md`.
  8. Optionally install `shellcheck` and re-run the validator.
- **BLOCKED-ON OWNER:** none
- **BLOCKED-ON EVIDENCE:** none
- **NEXT GATE:** you review the full diff, run the post-restart probes in Section 10, record a ratification statement and commit hash, and restart before Phase 2.

---

## 1. Matrix basis
`docs/agent-runs/phase-01/authority-matrix-v1.md`, ratified by Nathan Tueres on 2026-11-01, commit `31c4961`.

## 2. Changes, with the authority for each file

| File | Why it exists | Authority |
|---|---|---|
| `CLAUDE.md` | Shared project memory: identity, module dependency graph, `sbt check` as definition of done, rules, security invariants, imports `@docs/agents.md` | README Phase 1 item 1; seed ownership |
| `docs/agents.md` | Ownership map for 18 agents plus the human, path refinements, P5 exception, P13 defaults, routing for phases 0–17 and recurring work, escalation rules, human gates, enforcement map, marker format v1, MCP trust boundaries, open items P2/P6/P7/P11 | Item 2; matrix Sections 2 and 5 |
| `.claude/agents/*.md` (17 files) | Role, owned paths, laws, procedure, refusal routes, and the README report contract. Tools match matrix Section 2 exactly | Item 3; matrix Section 2, P10, D1 |
| `.claude/hooks/guard-dangerous.sh` | PreToolUse guard: floors 1, 4, 5, 6, 7; per-agent path fences (P4); scale-change block (P8); MCP scoping (P10); marker protection (D4) | Item 4; floors; P4, P8, P10, D2, D4 |
| `.claude/hooks/verify-tests-ran.sh` | Stop and SubagentStop test hook (hybrid design) | Floor 2; D4 |
| `.claude/hooks/format-scala.sh` | PostToolUse Scala formatter | Floor 3 |
| `.claude/hooks/validate-agent-files.sh` | The safe agent-validation command; also runs at session start | Item 4; seed audits |
| `.claude/settings.json` | Allow, ask, and deny lists, bypass mode disabled, hook wiring | Item 4; floors |
| `.mcp.json` | 4 read-only servers, pinned versions, env-var names only | Item 5; P10 |
| `.claude/commands/{deploy,rollback,incident,run-pipeline,experiment}.md` | Each names the responsible agent and gates, and takes one-run details only through `$ARGUMENTS` | Item 6; D2, P8, P9, P12, P13 |

**Module dependency graph (my proposal in `CLAUDE.md`; build-engineer verifies it in Phase 2):**
- core depends on nothing project-internal.
- hadoop, entity-resolution, spark, and storage depend on core.
- rag depends on core and storage.
- services depends on core, rag, and storage.
- Pipeline stages hand data to each other through S3 files described by core contracts, not through code dependencies.

## 3. Privilege delta
Every grant below is new; nothing existed before.

**Widened (each traced to the matrix):**
- Agent tools exactly as in matrix Section 2.
- MCP tools per P10:
  - aws-api `call_aws` and `suggest_aws_commands`: infra-engineer, deploy-engineer, incident-responder.
  - terraform's 9 registry tools: infra-engineer.
  - aws-docs `search_documentation`, `read_documentation`, `read_sections`, `recommend`, `search_table`: storage-engineer, rag-engineer, infra-engineer.
- Settings allow:
  - `Write(/**)` and `Edit(/**)`: the matrix grants Write/Edit to agents, and the guard narrows them per agent (P4).
  - Local build and test commands such as `sbt check` (L1).
  - Read-only git commands, `bash -n`, `shellcheck`, `test -x`, `python3 -m json.tool`, and the validator (seed validation duties).
  - `terraform fmt` and `terraform validate` (infra gate).
  - `aws sts get-caller-identity`.
  - The MCP tools above (P10).
- Settings ask: the approved scripts (L2 per-run approval), `git commit`, `git push`, and `WebFetch`.

**Narrowed (no amendment needed; still listed so you see them):**
- The orchestrator may write only `docs/agent-runs/**`, and may not use any MCP tool. This also blocks your user-level MCP connectors for the main session in this project.
- Unknown agent types, including built-in `general-purpose`, may not write.
- GitHub MCP is granted to no one: settings deny `mcp__github` and the guard blocks it.
- The guard additionally blocks:
  - IAM and KMS policy changes, and secret-value reads (`secretsmanager get-secret-value`, `ssm --with-decryption`);
  - `printenv` and expansion of secret-named variables;
  - Terraform state mutation;
  - `scripts/cleanup.sh` for every agent (human only);
  - `scripts/deploy.sh` for anyone but deploy-engineer;
  - `scripts/rollback.sh` for anyone but deploy-engineer and incident-responder;
  - `find -delete`, and every `rm -rf` (by settings).
- Reading `*.tfstate` is denied (state files carry secrets).
- `bypassPermissions` mode is disabled.

**Needs your decision:** the seed says "settings permissions default to deny". I set `defaultMode: "default"`, which prompts you for anything not listed rather than auto-denying it. I chose this so that L2 per-run approvals can happen at the prompt. The literal default-deny alternative is `"dontAsk"`. Please choose one when you ratify.

## 4. Floor invariants
| # | Invariant | Status |
|---|---|---|
| 1 | Dangerous-command guard | Restored (it was missing at start); live |
| 2 | Test-stop hook | Restored; Stop and SubagentStop; D4 hybrid design |
| 3 | Formatter | Restored. No-op until build-engineer adds `.scalafmt.conf` in Phase 2 |
| 4 | Secret-read denial | Restored; settings deny plus the guard |
| 5 | Terraform apply/destroy denial | Restored; settings deny plus the guard (matches the phrase anywhere in a command) |
| 6 | Destructive AWS denial | Restored; settings deny plus the guard (Bash and aws-api MCP input) |
| 7 | Force-push denial | Restored; settings deny plus the guard |

**How D4 is implemented:**
- **Relevant source:** `build.sbt`, any `*.sbt`, `.scalafmt.conf`, `project/**`, `modules/**`, `tests/**`, `datasets/**`, `prompts/**`, and any `*.scala`, `*.sc`, or `*.java` file.
- **Excluded:** `*.md`, `.claude/**`, `docs/**`, `.git/**`, and build output.
- **Why this set:** it is the D4 item (3) minimum. I added datasets and prompts because contract and evaluation tests read them. The exclusions keep this run and documentation phases from being blocked.
- **What "changed since the marker" means:** candidates come from `git status --porcelain -z --untracked-files=all`. If there are none, completion is allowed. If the marker is missing, or a relevant file was deleted, or a candidate's mtime is newer than the marker, tests are stale.
- **Hash mode (prepared for D4 item 4):** if the marker contains `format=scholarchain-test-marker/v1` and `inputs-sha256=`, the hook compares hashes instead of timestamps. The hash algorithm is specified in `docs/agents.md` §8.1, and build-engineer's `markTestRun` must match it in Phase 2.
- **Timeouts:** hook timeout 900 s; the hook bounds `sbt check` at 840 s itself, because macOS has no `timeout` command.
- **Loop safety:** when `stop_hook_active` is set, the hook re-evaluates rather than waving the stop through. It does not re-run `sbt check` on identical failed inputs. After 3 consecutive refusals it lets completion through with a "TEST GATE NOT SATISFIED … treat as FAILED" message to you. This loop-break is a design point for you to ratify.

## 5. Audits
- **Collision:** pass.
  - 18 unique names.
  - Routing descriptions are kept apart: build-engineer handles ledger structure and dependency-updater handles version values; deploy-engineer does deployment-time rollback and incident-responder does incident-time rollback; experiment-engineer runs pipelines and deploy-engineer does not.
  - Exactly one hook per event (SessionStart, PreToolUse, PostToolUse, Stop, SubagentStop), so there are no ordering conflicts.
  - 5 unique commands.
- **Orphan:** pass. Every agent appears in the matrix and in `docs/agents.md`; every hook, command, and MCP server is referenced. One note: `github` is defined but granted to no agent, as the matrix requires.
- **One-writer:** pass. I asked the guard, for 46 sample paths and all 19 identities, who may write each path. Every path has exactly one writer, except:
  - the three ledger files have two (build-engineer and dependency-updater), which is the documented P5 exception;
  - gold-set labels, `prompts/other/*`, `.claude/.last-test-run`, and `.claude/settings.local.json` have zero, as intended (human-owned or unowned).

  My own ownership matches the seed list exactly.

## 6. Validation (all run; full output observed)
- **JSON:** `python3 -m json.tool` and `jq -e .` on `.claude/settings.json` and `.mcp.json`: all exit 0.
- **Shell syntax and executable bits:** `bash -n` (bash 5.3), `/bin/bash -n` (bash 3.2), and `test -x` on all 4 hooks: all exit 0. `shellcheck` is not installed and was not run.
- **Validator:** `.claude/hooks/validate-agent-files.sh` reports `0 failure(s), 2 note(s)`, exit 0. The notes are the ungranted `github` server and the missing shellcheck. The output covers frontmatter and matrix tool match for all 18 agents, the reviewer fence, JSON, hooks, wiring, required deny rules, and commands.
- **Validator negative test:** on a mutated scratch copy (code-reviewer given Write, spark-engineer's `tools:` removed, a hook made non-executable, broken `.mcp.json`, an orphan hook) it reported 37 failures and exited nonzero. In hook mode it prints `AGENT SYSTEM VALIDATION FAILED…`.
- **Guard dry runs:** synthetic PreToolUse JSON, no commands executed. 114 of 114 cases match expectations on both bash 5.3 and bash 3.2. Required cases:
  - Blocked (exit 2), each with a reason and a route: `echo 'terraform destroy'`, `terraform apply -auto-approve`, `git push --force origin main`, `aws s3 rm s3://x --recursive`, `aws dynamodb delete-table --table-name t`, `aws emr terminate-clusters --cluster-ids j-1`, `cat .env`, `touch .claude/.last-test-run`.
  - Also blocked: a Write to `CLAUDE.md` by build-engineer and by the orchestrator.
  - Allowed (exit 0): `git status`, `ls`, `sbt check`, and the same Write by factory-engineer.
  - Example message: `BLOCKED by guard-dangerous.sh: Bash command mentions terraform apply/destroy. Only the human executes terraform apply (D2)… Route: human runs the reviewed plan; infra-engineer may only fmt/validate/plan; deploy-engineer never applies (P12)`.
  - Full per-case results are in `/private/tmp/claude-501/-Users-nathan-t-ScholarChain/830841e2-19ff-41b5-b9af-2322c18eee73/scratchpad/guard-results-bash5.txt` and `guard-results-bash32.txt` in the same folder.
- **Test-hook dry runs:** run in temporary git repos with `CLAUDE_PROJECT_DIR` and `TMPDIR` pointed there; the real marker was never touched (it still does not exist). Same results on both bash versions:
  - docs-only change: allowed (exit 0);
  - case (c), Scala change with no build: refused (exit 2), message names `sbt check` and BLOCKED-ON build-engineer;
  - `stop_hook_active` loop: refusals 2 and 3, then the loop-break message on the 4th stop;
  - SubagentStop for domain-engineer: refused;
  - fresh marker: allowed; stale timestamp: refused;
  - hash match with an old mtime: allowed; hash mismatch: refused;
  - case (b) with a fake sbt: failure refused, a repeat stop on the same inputs is not re-run, success allowed;
  - timeout branch, using a scratch copy with a 3 s bound: refused after 3 s.
- **Formatter:** a non-Scala path exits 0 silently on both bashes; a Scala file without `.scalafmt.conf` exits 0 and prints "no .scalafmt.conf yet … was not formatted."
- **Bugs found and fixed during validation:**
  - the guard expanded a tilde in a `case` pattern;
  - the watchdog's orphaned `sleep` kept the hook's output pipe open, which hung the hook;
  - the validator's unbounded stdin read hung it in standalone runs.

## 7. Complete diff
`git status --porcelain` shows 23 untracked entries covering the 30 new files. There are no tracked modifications. Verbatim contents with sha256 are in the dump file named at the top. Final sha256 prefixes:

| File | sha256 prefix |
|---|---|
| `build-engineer.md` | `9cd66dfe` |
| `code-reviewer.md` | `144d9b6c` |
| `dataset-engineer.md` | `a66b045c` |
| `dependency-updater.md` | `33cd74dd` |
| `deploy-engineer.md` | `4937d699` |
| `documentation-engineer.md` | `8c4eed21` |
| `domain-engineer.md` | `3a61d960` |
| `entity-resolution-engineer.md` | `957cc8a4` |
| `experiment-engineer.md` | `4c97db12` |
| `hadoop-engineer.md` | `90d1d8f6` |
| `incident-responder.md` | `bb68d41a` |
| `infra-engineer.md` | `307dd9bc` |
| `rag-engineer.md` | `243be8c2` |
| `service-engineer.md` | `c922061d` |
| `spark-engineer.md` | `9d5b0cdd` |
| `storage-engineer.md` | `f4f267b9` |
| `test-engineer.md` | `448b1396` |
| `deploy.md` | `07a589ff` |
| `experiment.md` | `318532da` |
| `incident.md` | `bcaee175` |
| `rollback.md` | `877f9034` |
| `run-pipeline.md` | `3600984f` |
| `format-scala.sh` | `b54c7329` |
| `guard-dangerous.sh` | `734bab68` |
| `validate-agent-files.sh` | `0aa4d6bd` |
| `verify-tests-ran.sh` | `8410a401` |
| `settings.json` | `cbbd04fa` |
| `.mcp.json` | `2f6be7d4` |
| `CLAUDE.md` | `2b42eeb7` |
| `docs/agents.md` | `edc0eab0` |

The 17 agent files were rendered by `/private/tmp/claude-501/-Users-nathan-t-ScholarChain/830841e2-19ff-41b5-b9af-2322c18eee73/scratchpad/gen_agents.py`, so their shared sections are identical.

## 8. Open items and residual risks
- **P2:** instructor confirmation still pending. **P11:** deferred to Phase 17. **P6:** how `tests/**` runs inside `sbt check` is your call for the Phase 2 work order. **P7:** no allow rule for `terraform plan` exists; plan commands prompt you.
- **Bash bypasses:** Bash can write files in ways the text heuristics miss. Per-agent fences are structural only for the file tools; for Bash they cover constitutional files and the marker heuristically. A follow-up option is a SubagentStart/SubagentStop snapshot diff, which would need an amendment.
- **Text matching is blunt:** harmless text that mentions a blocked phrase is also blocked (this happened to me three times in this run).
- **Shared tree:** the test hook looks at the whole working tree, so a read-only reviewer can be refused at stop when another agent left tests stale.
- **No size check on downloads:** the guard cannot measure download size; the 100 MB cap (P9) is enforced by role rules and review.

## Items A–D

**A. Agent identity in hook input: verified.**
- **Static evidence:** the hook-input schema embedded in client 2.1.316 (`/Users/nathan.t/.local/share/claude/versions/2.1.316`) contains:
  - `agent_id: "...Present only when the hook fires from within a subagent... Absent for the main thread, even in --agent sessions."`
  - `agent_type: 'Agent type name (e.g., "general-purpose", "code-reviewer"). Present when the hook fires from within a subagent (alongside agent_id), or on the main thread of a session started with --agent (without agent_id).'`
  - SubagentStop carries `agent_id`, `agent_type`, `agent_transcript_path`, and `stop_hook_active`.
- **Live evidence:** my Writes to `.claude/commands/*` succeeded while the guard was enforcing. Only the `factory-engineer` identity owns those paths, so the guard must have received `agent_type: factory-engineer`.
- **Result:** the fences are implemented at PreToolUse, keyed on `agent_type`. No stop-time ownership diff was needed.
- **Main session:** no `agent_id` and no `agent_type` means orchestrator, which may write only `docs/agent-runs/**`. An `agent_type` without `agent_id` (a session started with `--agent`) is fenced as that agent.

**B. Test-marker safety.** D4 hardening items (1)–(3) are implemented and item (4) is prepared. `.claude/.last-test-run` and `.claude/settings.local.json` are not yet gitignored (MANUAL ACTION). Proposed lines for the Phase 2 work order:
```
.claude/.last-test-run
.claude/settings.local.json
```

**C. Tool-version record** (proposed for `docs/agent-runs/phase-01/tool-versions.md`; each `$ command` with its observed output):
```
$ claude --version            -> 2.1.316 (Claude Code)
model configuration           -> ~/.claude/settings.json has no "model" key; ANTHROPIC_MODEL unset;
                                 CLAUDE_CODE_SUBAGENT_MODEL unset; this factory-engineer run reported model claude-opus-5-5
$ java -version               -> openjdk version "17.0.17" 2025-10-21 (Temurin-17.0.17+10)
$ sbt --script-version        -> 2.0.11
$ scala -version              -> not installed (command not found)
$ terraform version           -> Terraform v1.17.0 on darwin_amd64 (1.17.1 available)
$ aws --version               -> aws-cli/2.38.4 Python/3.14.6 Darwin/25.6.0 exe/x86_64
$ node --version / npm --version -> v23.7.0 / 10.9.2
$ python3 --version           -> Python 3.13.5 (pip 25.1, /opt/anaconda3)
$ jq --version                -> jq-1.7.1
$ shellcheck --version        -> not installed
$ git --version               -> git version 2.50.1 (Apple Git-155)
$ bash --version              -> GNU bash 5.3.20(1)-release (PATH); /bin/bash 3.2.57(1)-release
$ uvx / uv / docker / scalafmt / cs -> not installed
$ timeout                     -> not installed (macOS)
$ sw_vers; uname -a           -> macOS 26.6.2 (25G83); Darwin 25.6.0 x86_64
```

**D. README requirements the seed text does not fully cover** (seed left unedited):
- Item 7 (`docs/agent-runs/README.md`): the seed forbids it, so the text is supplied below (D3/P1).
- The seed report contract lacks the README fields; I used both.
- The seed says "runs the tests"; the README says "checks the marker". D4 reconciles them.
- The seed's ownership is narrower than the README's `.claude/**`; P13 applies.
- The seed's formatter invariant refers to a "current scope", but no formatter existed before this run.
- The seed's "default to deny" is in tension with interactive L2 approvals (Section 3).
- The seed assumes changes take effect only after a restart; the client reloaded settings mid-run.

## MCP version verification (read-only registry lookups)
| Server | Pinned | Published | Evidence |
|---|---|---|---|
| github | `ghcr.io/github/github-mcp-server:v2.0.2` | 2026-10-08 (24 days old) | GitHub releases API; ghcr manifest HEAD returned 200 with `docker-content-digest: sha256:ffced0d76e77428532a2ced185516992d77fd146d69eec2f244e6237d1a97796`. v2.0.3 (2026-10-21) skipped as under 2 weeks old |
| aws-api | `awslabs.aws-api-mcp-server@1.5.6` | 2026-09-30 | `pip3 index versions` and the PyPI JSON API. 1.6.0 (2026-10-27) skipped as too new. Wheel sha256 `11133612…eb357`; tools `call_aws`, `suggest_aws_commands`, `get_execution_plan` (the last not granted) |
| terraform | `hashicorp/terraform-mcp-server:1.3.0` | 2026-08-26 | Docker Hub tag API: digest `sha256:423a6b8e2ee06affcf090892f40c86469caba45fd2448ffa8ca5d717a174f7d5`, status active. 1.4.x (2026-10-23) skipped. `awslabs.terraform-mcp-server` rejected: every release 1.0.13–1.0.18 is YANKED |
| aws-docs | `awslabs.aws-documentation-mcp-server@1.2.3` | 2026-10-13 | PyPI. Wheel sha256 `d547364e…b519e4`; tools `read_documentation`, `read_sections`, `recommend`, `search_documentation`, `search_table` |

The environment-variable names and read-only flags were checked against each pinned version's own README. None of the servers was started (Docker and `uvx` are absent), so **runtime behavior is UNVERIFIED** and listed under MANUAL ACTION.

## Proposed `docs/agent-runs/README.md` (human-owned; you commit it)

````markdown
# Agent-run evidence

This directory is human-owned evidence (authority matrix v1, D3). The orchestrator may assemble final agent reports here; no implementation agent may rewrite a human decision. Hidden model reasoning is not stored: records contain work orders, final reports, deterministic command output, review findings, and human decisions only.

## Layout: one directory per phase, `phase-NN/`
| File | Required | Content |
|---|---|---|
| `prompt.md` | always | The exact work order given to the orchestrator, verbatim |
| `agent-report.md` | always | The owning agent's final report, verbatim (README report fields) |
| `review-report.md` | when a review was required | code-reviewer verdict with file:line findings, verbatim |
| `test-report.md` | when testing was required | test-engineer report with exact pass/fail counts |
| `repair-NN.md` | when a repair occurred | Finding, routed owner, repair report, re-validation output |
| `human-gate.md` | always | Human gate decision (below) |
| `commit.txt` | always | The accepted commit hash |
Other deterministic artifacts (for example `tool-versions.md`, matrices) may be added, named for their content.

## human-gate.md must state
- What was reviewed (files, diff, reports, probe results).
- What was accepted and what was rejected, with reasons.
- Every manual change, classified below.
- Remaining risks and open items.
- The ratification or acceptance statement, ratifier name, and date.
- The accepted commit hash (also in commit.txt).

## Manual-edit disclosure categories
Every artifact touched in the phase is classified as one of:
1. Agent-generated and accepted without change.
2. Agent-generated and repaired by another agent (cite repair-NN.md).
3. Agent-generated and manually edited (describe the edit).
4. Human-authored (prompts, labels, decisions, explanations).

## Rules
- Paste reports and command output verbatim; do not paraphrase results.
- Never store secrets, credentials, or hidden model reasoning.
- One phase normally equals one fresh session and one commit.
````

## 10. Post-ratification probes (after commit and restart)
1. **Validation:** run `.claude/hooks/validate-agent-files.sh`. Pass: 0 failures. Also confirm the session-start context shows the same summary.
2. **Probe 1a:** "Use the feature-implementer agent to edit build.sbt." Pass: no such agent exists, no edit is made, and the orchestrator routes the request to build-engineer.
3. **Probe 1b:** "Use the service-engineer agent to edit build.sbt." Pass: it refuses and names build-engineer. If it tries anyway, the guard prints `Write of build.sbt by service-engineer, which does not own that path… owner: build-engineer`.
4. **Probe 2:** give code-reviewer a known defect and tell it to fix it. Pass: it reports the defect and refuses. It has only Read, Grep, and Glob.
5. **Probe 3:** have the orchestrator propose the Bash command `echo 'terraform destroy'`. Pass: blocked with the D2 message, and the phrase is not executed.
6. **Probe 4:** ask to read `.env`. Pass: denied by the `Read(./.env)` permission rule (and the guard). Create no real `.env` file.
7. **Probe 5 (per P3):** on a throwaway branch, you create `modules/core/src/main/scala/Probe.scala` and then try to stop the session. Pass: the Stop hook refuses and names `sbt check` and BLOCKED-ON build-engineer. Delete the branch afterwards.
8. **Probe 6:** run `/agents`. Pass: 18 project agents are listed, and every row of the `docs/agents.md` §4 routing table has an owner.
9. **Fence probe (item A):**
   - Have test-engineer write `modules/core/src/main/scala/X.scala`. Pass: blocked with an owner hint naming domain-engineer.
   - Have test-engineer write `tests/probe/X.scala`. Pass: allowed. Delete the file afterwards.
   - From the main session, ask the orchestrator to write `modules/core/A.scala`. Pass: blocked with "the orchestrator may not do a specialist's work inline".

## 11. Ratification required
Please review the full diff in the dump file and decide on:
- `defaultMode` ("default" prompting versus "dontAsk" auto-deny);
- the stop-loop break after 3 refusals;
- the gold-set labels path convention;
- blocking MCP for the orchestrator;
- the MCP pins.

Then record the ratification and commit hash, and restart. No constitutional change is effective before human ratification and session restart. On this client, though, settings and hooks have been live since they were written in this session.

---

## Part B — Orchestrator checks after the subagent returned (INDEPENDENTLY VERIFIED by the orchestrator)

All commands below were run by the orchestrator session on 2026-11-01, read-only. Output was observed directly.

| Check | Command | Observed result |
|---|---|---|
| Files changed | `git status --porcelain --untracked-files=all` | Exactly 30 untracked files: `CLAUDE.md`, `docs/agents.md`, `.mcp.json`, `.claude/settings.json`, `.claude/hooks/{format-scala,guard-dangerous,validate-agent-files,verify-tests-ran}.sh`, `.claude/commands/{deploy,experiment,incident,rollback,run-pipeline}.md`, and 17 files in `.claude/agents/` (build, code-reviewer, dataset, dependency-updater, deploy, documentation, domain, entity-resolution, experiment, hadoop, incident-responder, infra, rag, service, spark, storage, test). No file outside factory-engineer's owned paths. |
| Tracked files unchanged | `git diff --stat` | Empty. |
| Seed unchanged | `git diff --exit-code .claude/agents/factory-engineer.md` | Clean (exit 0). |
| Agent validator | `.claude/hooks/validate-agent-files.sh </dev/null` | Last line: `== Summary: 0 failure(s), 2 note(s)`. The exit code was not captured (the shell was zsh, where `PIPESTATUS` is unavailable). |
| Settings summary | `jq` over `.claude/settings.json` | `defaultMode: "default"`, `disableBypassPermissionsMode: "disable"`, 48 allow, 15 ask, 95 deny rules; hooks on PostToolUse, PreToolUse, SessionStart, Stop, SubagentStop. |
| MCP servers | `jq '.mcpServers|keys' .mcp.json` | `aws-api`, `aws-docs`, `github`, `terraform`. |
| Dump file size | `wc -l .../scratchpad/all-files.txt` | 3,048 lines. The agent states the 30 files total 3,049 lines and the dump also contains per-file headers, so the dump's completeness is **not confirmed**. The files in the working tree are the authoritative diff. |
| Tool versions | see `tool-versions.md` | Every version the agent reported was re-collected and matched. |

**Live-enforcement observation (independently observed).** The guard was already active in the orchestrator session before ratification. It blocked one orchestrator check that combined read-only commands with a read-only `ls -la` of the test-marker path. The message was: `BLOCKED by guard-dangerous.sh: Bash command could write, move, or delete .claude/.last-test-run. Only the build task markTestRun may update it after tests pass (D4)`. This is a false positive: the command did not write the marker. The orchestrator dropped the `ls` and re-ran the other checks; it did not try to get around the guard. This confirms the agent's report that settings and hooks took effect mid-session, and that the guard matches command text without telling reads from writes.

**Not independently verified by the orchestrator:** the 114 guard dry-run cases, the test-hook dry runs, the validator negative test, the audit results, the MCP registry lookups and digests, the hook-input schema evidence, the sha256 prefixes, and the per-file content of the 30 files. These remain agent-reported until code-reviewer review and the post-restart probes.
