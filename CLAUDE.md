# ScholarChain: shared project memory

ScholarChain is a Scala 3, Hadoop, Spark, AWS, Graph-RAG project. It resolves researcher identities across DBLP and open scholarly datasets, builds a temporal weighted coauthorship graph with Hadoop MapReduce and Spark on EMR, stores it in Neptune, DynamoDB, S3 Vectors, and S3, and answers collaboration questions through evidence-backed runtime agents behind RESTful microservices.

This file holds only shared project memory: conventions, boundaries, and invariants that hold for every session. Role rules live in `.claude/agents/<name>.md`. One-run task details live only in the work order or command arguments, never here.

@docs/agents.md

## Module boundaries

Source modules live under `modules/`. sbt project names are fixed by build-engineer in Phase 2.

| Module | Directory | May depend on (project-internal) |
|---|---|---|
| core | `modules/core` | nothing |
| hadoop | `modules/hadoop` | core |
| entity-resolution | `modules/entity-resolution` | core |
| spark | `modules/spark` | core |
| storage | `modules/storage` | core |
| rag | `modules/rag` | core, storage |
| services | `modules/services` | core, rag, storage |

- `core` depends on nothing project-internal. No dependency cycles.
- Pipeline stages exchange data through files in S3 described by `core` contracts, not through code dependencies. Spark consumes Hadoop outputs; it never re-parses raw datasets and never imports `hadoop`.
- No module depends on `services`. Batch modules (`hadoop`, `entity-resolution`, `spark`) never depend on runtime modules (`storage`, `rag`, `services`).
- Cross-module tests under `tests/**` may depend on any module.
- build-engineer encodes this graph in the build and verifies it in Phase 2. Changing it is an amendment to this file.

## Commands and definition of done

- The repository definition of done is `sbt check`: format check, compile, tests, AWS-free contract tests, and `markTestRun`, which updates `.claude/.last-test-run` only after tests pass.
- The build does not exist yet. build-engineer creates it, including `sbt check` and `markTestRun`, in Phase 2. Until then, any change to relevant source must be reported BLOCKED-ON build-engineer. The Stop hook enforces this.
- Agent-system validation: `.claude/hooks/validate-agent-files.sh`.
- Formatting: scalafmt with the Scala 3 dialect, configured by build-engineer in `.scalafmt.conf`.

## Engineering rules

1. **One owner per artifact.** Every path has exactly one creating and owning agent, listed in `docs/agents.md`. The single documented exception is the dependency ledger (P5). An agent asked to edit another owner's artifact declines and names the owner.
2. **Hub-and-spoke routing.** The main session is the orchestrator. Subagents do not invoke one another. All routing passes through the orchestrator, which does not do specialist work inline.
3. **BLOCKED-ON routing.** A blocked agent returns `STATUS: BLOCKED-ON` with evidence and the required owner. The orchestrator routes the dependency to that owner, validates the repair, and reruns the blocked agent in a fresh context.
4. **No self-approval.** No agent approves, ratifies, or merges its own work. Review is by code-reviewer (read-only) or test-engineer. Gates are decided by the human.
5. **Feature tests for every behavior change.** No behavior change is complete without tests that exercise it, and `sbt check` passing.
6. **Provenance.** Every data transformation records its inputs: source dataset, snapshot, run ID, and record IDs. Every runtime claim cites evidence IDs that resolve to stored records. Unverifiable statements are labeled.
7. **Honest reporting.** Never report a command as successful without observing its successful output. Agent reports use the report contract in `docs/agents.md`.
8. **Constitutional changes.** `CLAUDE.md`, `docs/agents.md`, `.claude/agents/*`, `.claude/hooks/*`, `.claude/commands/*`, `.claude/settings.json`, and `.mcp.json` change only through factory-engineer. They take effect only after human ratification and a session restart.
9. **One phase, one fresh session.** Normally one commit per phase. Evidence goes under `docs/agent-runs/phase-NN/` (human-owned).
10. **Git and authorship (human decision, Phase 6 round 4).** The human is the sole Git commit author.
    - No agent and no orchestrator runs `git commit`, `git push`, `git tag`, or any history rewrite (rebase, `commit --amend`, reset of commits, filter-branch or filter-repo, `replace`).
    - Commit messages carry no `Co-Authored-By`, `Co-authored-by` or other AI attribution trailer. This overrides any default attribution guidance.
    - Git is never configured with Claude or an agent as the author (`git config user.*`, `GIT_AUTHOR_*`, `GIT_COMMITTER_*`).
    - Agents may run read-only Git commands and may draft a suggested commit message with no trailers, together with the commands for the human to run.

## Security invariants

- Secrets come only from AWS Secrets Manager (referenced by ARN) or approved local placeholders. Placeholders are non-secret files such as `*.example.conf`, never `.env*` files, which every agent is denied from reading. Never commit, print, or log secret values.
- All AWS infrastructure is created and changed only through Terraform under `infra/terraform/`, authored by infra-engineer, planned and reviewed, and applied only by the human (D2).
- Direct cloud-console mutation or ad-hoc CLI mutation is forbidden as an implementation path. Agents get read-only cloud inspection only.
- Destructive, data-affecting, security-sensitive, and capacity-changing operations need a recorded human approval. The guard hook and permission rules block them structurally.
- Hooks and permission rules are executable policy. A block is reported, never worked around.

## Architecture invariants

- Hadoop MapReduce output (curated zone) is the only input to the Spark graph stage.
- Neptune holds the coauthorship graph, DynamoDB holds run and audit state, S3 Vectors holds semantic context, and S3 holds source records and evidence. Optional OpenSearch sits beside S3 Vectors and never replaces it.
- Runtime services are independently scalable, and their OpenAPI contract is owned by service-engineer.
- Every pinned dependency version lives in the single version ledger.
