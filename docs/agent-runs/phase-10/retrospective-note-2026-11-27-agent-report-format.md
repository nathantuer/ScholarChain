# Retrospective note: Phase 10 agent report archive format

- **Written:** 2026-11-27, by the orchestrator under human decision G11-5
  (`docs/agent-runs/phase-11/decision-register.md`). Retrospective; nothing in Phase 10 is changed.

The agent reports archived under `docs/agent-runs/phase-10/agent-reports/` (and the review archives under
`docs/agent-runs/phase-10/reviews/`) are **faithful condensations** of the agents' hand-back reports, not
verbatim copies. Each file says so in its own header ("Condensed faithfully", "Faithful condensation").
Some archives abbreviate repository paths and do not reproduce every `docs/agents.md` §7 label as a plain
`LABEL:` line. This does not meet the autograder backlog rule AG-15 (`docs/autograder-repair-backlog.md`,
"Phase 9 onward: agent report requirements", items 1-2), which requires verbatim archives with full
repository-relative paths.

The original hand-back texts are not reconstructed here: they existed only in the orchestrator's session
and were not saved verbatim, and recreating them would misrepresent the historical record. The Phase 10
archives remain as written. The Phase 10 implementation, tests, check results and gate decisions recorded
in `docs/agent-runs/phase-10/` are unaffected by this note.

From Phase 11 on, agent reports and reviews are archived verbatim (`docs/agent-runs/phase-11/`), with any
substitution (for example raw Unicode control characters written as `[raw U+XXXX]`) disclosed in the
archive header.
