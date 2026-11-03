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
