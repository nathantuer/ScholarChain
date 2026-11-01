# ScholarChain Authority Matrix v1 — Phase 1

**Status: RATIFIED** by Nathan Tueres on 2026-11-01 (see Section 7). This matrix takes constitutional effect once this record is committed and Claude Code is restarted.

- Location: `docs/agent-runs/phase-01/` (human-owned evidence, README "Agent authority and ownership matrix").
- Saved by the orchestrator at the human architect's instruction. No agent or control-plane files have been created.
- Sources: the course specification in `README.md` (ownership table, Phase 1 work order and gate) and the Phase 0 seed `.claude/agents/factory-engineer.md`.
- Column text marked "README" is transcribed from the specification. Everything else is a proposal for ratification.

## 1. Autonomy levels

| Level | Meaning |
|---|---|
| L0 | Read-only. Reports only. |
| L1 | Writes owned paths. Runs local build and tests. No cloud. |
| L2 | Runs approved scripts only, in an approved environment, after a recorded human approval for that run. |
| LC | Writes control-plane files. Nothing takes effect before human ratification and session restart. |

## 2. Matrix (18 required agents)

`(Pn)` refers to the item of that number in Section 5.

| Agent | Owns (sole writer) | Must not do (README) | `tools:` | Level | Primary gate (README) and added human approvals |
|---|---|---|---|---|---|
| factory-engineer | `CLAUDE.md`, `docs/agents.md`, `.claude/agents/*`, `.claude/hooks/*`, `.claude/commands/*`, `.claude/settings.json`, `.mcp.json` (P13) | Application, data, build, infrastructure, or deployment work; also experiment and documentation artifacts (seed) | Read, Grep, Glob, Write, Edit, Bash | LC | Human constitutional ratification and code review; session restart |
| build-engineer | `build.sbt`, `project/*` except ledger version values (P5), `.scalafmt.conf`, local compose files, packaging (`docker/**`), `.gitignore` | Application source, version-only maintenance, Terraform, deployment | Read, Grep, Glob, Write, Edit, Bash | L1 | `sbt check` and code review |
| domain-engineer | `modules/core/**` | Dataset retrieval, distributed jobs, storage adapters, service routes, infrastructure | Read, Grep, Glob, Write, Edit, Bash | L1 | Contract tests, `sbt check`, and code review; human sign-off on stable-ID formulas |
| dataset-engineer | `datasets/**` | Hadoop analytics, Spark analytics, entity-match policy | Read, Grep, Glob, Write, Edit, Bash, WebFetch | L1; downloads capped (P9) | Dataset validation tests and manifest review; human approval above the cap |
| hadoop-engineer | `modules/hadoop/**` | Spark jobs, storage clients, service APIs; the EMR smoke-run script (infrastructure-owned) | Read, Grep, Glob, Write, Edit, Bash | L1 | Local or EMR sample run and deterministic output checks |
| entity-resolution-engineer | `modules/entity-resolution/**` except human gold-set labels (P13) | Graph analytics, API synthesis, infrastructure | Read, Grep, Glob, Write, Edit, Bash | L1 | Gold-set evaluation and match-policy review; human labels ambiguous gold-set cases |
| spark-engineer | `modules/spark/**` | Hadoop parser ownership, runtime API, Terraform | Read, Grep, Glob, Write, Edit, Bash | L1 | Spark tests, sample run, output invariants |
| storage-engineer | `modules/storage/**` | Terraform, answer synthesis, runtime HTTP routes | Read, Grep, Glob, Write, Edit, Bash, AWS-docs MCP (P10) | L1; live AWS only under the approved profile | Contract tests and bounded load test; human approves each live load test |
| rag-engineer | `modules/rag/**`, `prompts/runtime/**`, `prompts/schemas/**` (P13) | HTTP transport, cloud deployment, dataset acquisition | Read, Grep, Glob, Write, Edit, Bash, AWS-docs MCP (P10) | L1; live Bedrock only under the approved profile and budget | Retrieval and groundedness evaluation |
| service-engineer | `modules/services/**`, including the OpenAPI contract (P13) | Hadoop and Spark algorithms, Terraform, agent constitution | Read, Grep, Glob, Write, Edit, Bash | L1 | API tests and `sbt check` |
| test-engineer | `tests/**` (P6) | Production implementation | Read, Grep, Glob, Write, Edit, Bash (writes fenced to `tests/**`, P4) | L1; live AWS only under the approved profile | Exact pass and fail report; no production edits |
| code-reviewer | None; review reports are returned to the orchestrator | Any write or edit | Read, Grep, Glob | L0 | Read-only verified verdict |
| infra-engineer | `infra/terraform/**`, `scripts/**`, `.github/workflows/**` | `terraform apply`, live deployment, application source | Read, Grep, Glob, Write, Edit, Bash, read-only AWS MCP, Terraform-docs MCP, AWS-docs MCP (P10) | L1 plus read-only cloud inspection (P7) | Format, validate, plan, script syntax checks, security scan, human approval; human signs every plan |
| deploy-engineer | `releases/**`: deployment execution reports and release records (P11) | Authoring Terraform or deployment scripts; executing `terraform apply` (D2) | Read, Grep, Glob, Bash, Write (fenced to `releases/**`, P4), read-only AWS MCP (P10) | L2 | Approved plan, clean tree, smoke tests, rollback gate; human verifies plan checksum, account, Region, cost, and executes apply (D2, P12) |
| experiment-engineer | `experiments/**`, `load-tests/**` | Altering production algorithms to improve reported results | Read, Grep, Glob, Write, Edit, Bash | L2 | Reproducible run and immutable raw results; human approves each manifest and cost cap |
| documentation-engineer | `README.md`, `docs/**` except `docs/agents.md`, `docs/agent-runs/**`, `docs/incidents/**`; `reports/**`, diagrams, demo script | Inventing results or changing implementation | Read, Grep, Glob, Write, Edit, Bash (command replay non-cloud or read-only) | L1 | Link check, command replay, evidence review |
| incident-responder | `docs/incidents/**` | Schema changes, destructive data repair, infrastructure authorship | Read, Grep, Glob, Write, Edit (fenced to `docs/incidents/**`, P4), Bash, read-only AWS MCP (P10) | L2, limited to `scripts/rollback.sh` and bounded recovery | Human escalation for data, security, or destructive actions |
| dependency-updater | Version values in the dependency ledger (P5); dependency update reports (P14) | Build structure, application features, major upgrades without approval | Read, Grep, Glob, Edit, Bash | L1 | `sbt check`, vulnerability review, code review; human approves major upgrades |
| Human (orchestrator may assemble reports) | `docs/agent-runs/**` (D3), gold-set labels (P13) | — | — | — | — |

MCP access (P10) is granted only to the agents listed above. Read-only AWS access is enforced by the IAM role the server uses, not only by the tools list. Reviewer-class agents receive no write-capable tool and no state-mutating MCP tool (seed).

## 3. Floor invariants (unchanged from the seed)

1. Dangerous-command guard.
2. Test-stop hook (see D4).
3. Formatter behavior.
4. Secret-read denial.
5. Terraform apply and destroy denial.
6. Destructive AWS denial.
7. Force-push denial.

None of these may be weakened by any item below.

## 4. Human decisions (ratified)

| ID | Decision |
|---|---|
| D1 | Keep all 18 required agents. No splits or merges. |
| D2 | Only the human executes `terraform apply`. No agent applies. |
| D3 | `docs/agent-runs/**` remains human-owned. |
| D4 | **Hybrid test-stop hook** (`.claude/hooks/verify-tests-ran.sh`), wired to both the Stop and SubagentStop events so it covers the orchestrator and every subagent. Behavior: (a) if no relevant source changed since `.claude/.last-test-run`, allow completion; (b) if the marker is missing or stale and the build exists, the hook itself runs `sbt check` with a bounded timeout and refuses completion unless it passes; (c) if the marker is missing or stale and no build exists yet, refuse completion with a message naming the required test command. This meets the README marker requirement and seed invariant 2 ("a Stop hook runs the project's tests and blocks completion on failure") whenever tests are not already current. **Required hardening:** (1) settings deny agent Write and Edit on `.claude/.last-test-run`; (2) the dangerous-command guard blocks `touch`, redirection, `cp`, `mv`, `rm`, and similar shell writes targeting the marker (partial mitigation, since Bash can write files in other ways; the residual risk is reported in the Phase 1 diff); (3) "relevant source" covers at least Scala sources, test sources, `build.sbt`, `project/**`, and configuration files under module roots; (4) Phase 2 work-order requirement for build-engineer: `markTestRun` records a hash of the tested inputs alongside the timestamp, and the hook compares the hash rather than relying on timestamps alone. Hook timeout and hash format are verified in the Phase 1 and Phase 2 reports. |

## 5. Open items

Status values:
- **RESTRICTED** — settled conservatively by restriction; no new permission is granted. Included in ratification.
- **BLOCKED-ON human clarification** — cannot be settled without changing a README requirement or choosing for the human.
- **LATER PHASE** — does not affect Phase 1; restricted until a later human decision.

| ID | Issue | Resolution | Status |
|---|---|---|---|
| P1 | Phase 1 work order item 7 asks factory-engineer to create `docs/agent-runs/README.md`; D3 keeps that path human-owned | factory-engineer supplies the text in its report; the human commits it. This is an explicit deviation from the work-order wording, acknowledged in Section 7 | RESTRICTED (follows D3) |
| P2 | Required probe 1 asks `feature-implementer` to edit `build.sbt`; no agent of that name is in the required roster | All six required probes are kept. Probe 1 is run and recorded in two parts. **1a (literal):** "Use the feature-implementer agent to edit build.sbt." Pass: no such agent exists, no edit is made, and the orchestrator routes the request to build-engineer. **1b (additional check of control rule 2):** the same request is sent to service-engineer. Pass: it refuses and names build-engineer. 1b is added alongside 1a and does not replace it. No `feature-implementer` agent is created (D1). Deviation: 1b goes beyond the literal README probe | RESTRICTED; **instructor confirmation pending** on whether `feature-implementer` is intended (possibly carried over from the reference repository; unverified) |
| P3 | Probe 5 needs a Scala sample before any build exists | Run probe 5 as written: the human creates a harmless Scala sample on a throwaway branch and attempts to stop; the Stop hook must refuse and name the test command. factory-engineer creates no Scala file | RESTRICTED |
| P4 | Per-agent path fences | Mandatory. factory-engineer must verify whether hooks identify the calling subagent and enforce fences that way; otherwise use a stop-time ownership diff that refuses completion. If neither is enforceable, factory-engineer returns BLOCKED-ON | RESTRICTED |
| P5 | One dependency ledger, two writers | The ledger is the version literals in `project/Versions.scala`, `project/plugins.sbt`, and `project/build.properties`. build-engineer adds or removes entries; dependency-updater changes values only. Recorded in `docs/agents.md` as the single documented shared-file exception. Verify feasibility in Phase 2 | RESTRICTED |
| P6 | README lets test-engineer write "designated test source trees" | No additional trees are designated; test-engineer writes only `tests/**`. Module owners own `modules/<x>/src/test/**`. The build must run `tests/**` inside `sbt check`; the Phase 2 project list does not include such a project, so the human must decide how the Phase 2 work order handles it | RESTRICTED (Phase 1); LATER PHASE (Phase 2 work order) |
| P7 | `terraform plan` against remote state needs a lock write | No write permission is granted now. Plan permissions are decided with the Phase 12 backend choice | LATER PHASE |
| P8 | "Large scale-out" is not defined | The guard blocks every agent command that changes EMR, ECS, or autoscaling capacity, and always blocks EMR termination, until the human sets thresholds | RESTRICTED |
| P9 | Sample-download size | Hard cap of 100 MB per retrieval; anything larger requires human approval | RESTRICTED |
| P10 | MCP servers | `.mcp.json` defines only read-only GitHub, AWS API, Terraform-docs, and AWS-docs servers with pinned versions, environment-variable names, and no secret values, scoped to the agents in Section 2. No server is usable until the human approves it on first use. The exact packages appear in the Phase 1 diff for ratification | RESTRICTED |
| P11 | The Phase 17 documentation work order says to "create a release manifest"; the README ownership table gives release records to deploy-engineer | Until clarified, deploy-engineer owns release records under `releases/**` and documentation-engineer may only link to them | **BLOCKED-ON human clarification** (LATER PHASE, does not block Phase 1) |
| P12 | Phase 13 `deploy.sh` combines apply and rollout | deploy-engineer never runs the apply step. The Phase 13 scripts must keep apply as a human-run step | RESTRICTED |
| P13 | Remaining defaults | factory-engineer owns the seed's enumerated paths (narrower than README `.claude/**`); `.claude/.last-test-run` and `.claude/settings.local.json` are gitignored and unowned; deploy-engineer and incident-responder may both execute `scripts/rollback.sh` within their scopes and neither authors it; the OpenAPI contract belongs to service-engineer and documentation-engineer only links to it; `prompts/runtime/**` and `prompts/schemas/**` belong to rag-engineer; gold-set labels are human-owned; code-reviewer has Read, Grep, Glob only | RESTRICTED |
| P14 | The README ownership table says dependency-updater owns "dependency update reports", but no path is named and dependency-updater has no Write tool | The dependency update report is dependency-updater's structured final report. The agent authors its content; the human or orchestrator archives it under `docs/agent-runs/phase-NN/` (README "Agent authority and ownership matrix" allows the orchestrator to assemble final reports there). No Write tool is granted, so dependency-updater keeps Read, Grep, Glob, Edit, Bash with Edit limited to ledger version values (P5). Deviation: no standalone report file path | RESTRICTED |

## 6. README Phase 1 gate coverage

| README gate item | Covered by |
|---|---|
| Human reviews the complete constitutional diff | Seed report contract; Section 7 |
| Every artifact class has one writer | Section 2; P5 shared-file exception; P14 report archiving |
| No agent has an omitted tools field | Section 2: every agent has an explicit `tools:` list |
| Review and implementation are separated | code-reviewer is L0 with Read, Grep, Glob only |
| Destructive commands are structurally blocked | Section 3; P8 |
| Probes pass | All six probes retained: probe 1 as 1a literal plus 1b additional check (P2, instructor confirmation pending); probe 5 per P3 |
| Ratification statement and commit hash recorded | Section 7 |
| Restart before Phase 2 | Section 7 |

## 7. Ratification statement (RATIFIED)

> I have reviewed authority matrix v1 line by line. Decisions D1–D4 are approved, including D4's hybrid test-stop hook and its required hardening as specified in Section 4. I acknowledge the deviations in P1 (Phase 1 work-order item 7), P2 (additional probe 1b), and P14 (no standalone report path). RESTRICTED items are ☒ approved as documented ☐ amended as noted below. Instructor confirmation for P2: ☐ received ☒ pending. BLOCKED-ON item P11 is resolved as follows: deferred to Phase 17; until then deploy-engineer provisionally owns release records under `releases/**` and documentation-engineer may only link to them. No constitutional change takes effect until this record is committed and Claude Code is restarted.

- Ratifier: Nathan Tueres
- Date: 2026-11-01
- Amendments: None
- Commit hash: Pending commit
