# Phase 0 — Work order

> **Evidence status:** These records were written after the fact, on 2026-11-01, after Phase 1 had been committed. The prompt text below is **verbatim**. It was copied from the Phase 0 Claude Code session transcript, not rewritten from memory.

## Provenance

| Item | Value | Source |
|---|---|---|
| Session ID | `0bafa33e-1b8c-4896-8eab-c557328f49c4` | Local Claude Code transcript (`~/.claude/projects/-Users-nathan-t-ScholarChain/0bafa33e-….jsonl`) |
| Claude Code version | 2.1.316 | `version` field on the session's API-request records |
| Model | `claude-opus-5-5` (Opus 5.5) | Model attachment in the session transcript |
| Permission mode | `default` | Session transcript |
| Executor | Plain orchestrator session. No subagent was invoked, and no other agent existed at the time | Transcript (the only tool used for the work order was `Write`) |
| Work order submitted | 2026-11-01T19:43:34Z | Transcript timestamp |

The transcript is stored outside the repository and is not committed. It is local session data on the human architect's machine.

## Exact work order (prompt 1)

Pasted by the human architect. It matches the README "Phase 0: plant the seed agent" work order word for word, except for the surrounding code fence. This was checked with `diff`.

```text
Create exactly one file, .claude/agents/factory-engineer.md, and nothing else.

The agent must create and maintain the ScholarChain agent system from an authority matrix. Its owned artifacts are CLAUDE.md, docs/agents.md, .claude/agents/*, .claude/hooks/*, .claude/commands/*, .claude/settings.json, and .mcp.json.

Frontmatter requirements:
- name: factory-engineer
- description: a routing-grade description stating that it creates and maintains the agent system from scratch, prepares constitutional diffs, and never self-ratifies
- tools: Read, Grep, Glob, Write, Edit, Bash

Body requirements:
- State that all controlled files are constitutional.
- Require a human-ratified authority matrix before widening tools, ownership, or autonomy.
- Require least privilege and explicit tools fields.
- Forbid reviewer agents from receiving write tools.
- Separate timeless role rules, shared project memory, and one-run task details.
- Preserve floor invariants for dangerous-command guards, test-stop hooks, formatter behavior, secret-read denial, terraform apply and destroy denial, destructive AWS denial, and force-push denial.
- Require collision, orphan, and one-writer-per-artifact audits.
- Require JSON parsing, shell syntax checks, executable-bit checks, and a complete diff report.
- Forbid the agent from authoring application, data, build, infrastructure, experiment, or documentation artifacts outside the agent-control system.
- End with a report contract and a statement that no constitutional change is effective before human ratification and session restart.

Print the complete file and stop. Do not create any other artifact.
```

## Follow-up prompts in the same session (verbatim)

The human sent two read-only follow-up prompts in the same session. Their results are in `agent-report.md` and `review-report.md`.

Prompt 2, 2026-11-01T19:46:06Z:

```text
Read-only verification only. Check git status and confirm that Phase 0 created exactly one file: .claude/agents/factory-engineer.md. Do not create or modify anything. Report the results and stop.
```

Prompt 3, 2026-11-01T19:47:16Z:

```text
Read-only review. Compare .claude/agents/factory-engineer.md against the Phase 0 requirements and the authority matrix in README.md. Identify any missing requirements, contradictions, or issues that could block Phase 1. Do not modify any files. Report findings and stop.
```

The session ended with `/exit` at 2026-11-01T20:01:10Z.
