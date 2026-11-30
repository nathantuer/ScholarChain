# Agent report: DOC-F (documentation-engineer), returned 13:59 CST, 2026-11-30

The orchestrator transcribed the report content.

**STATUS:** COMPLETE
**OWNER:** documentation-engineer
**WORK ORDER:** `../work-orders/DOC-F.md`
**FILES CREATED:** none

**FILES MODIFIED:**
- README.md
- reports/final-report.md
- docs/evaluation.md
- docs/architecture.md
- docs/demo-script.md (full rewrite)
- docs/data-lineage.md
- docs/threat-model.md
- docs/runbook.md
- docs/api.md
- docs/service-limits.md

**Not touched:**
- docs/assignment.md (sha256 `6a0eddad…62695`, unchanged)
- docs/agent-runs/**, docs/incidents/**, docs/agents.md, releases/
- source, tests, build, infra and scripts

## Changes

### README
- **Header:** the email, tag and video are marked HUMAN TODO.
- **Status block:** organised by the four categories.
- **New sections:**
  - running locally: route A (placeholder) and route B (real data, lexical embedder);
  - the cloud route and its known defects.
- **Automation table:** shows actual outcomes.
- **Cleanup:** includes the provisional cost.
- **Minimum criteria:**
  - 5 and 6 met;
  - 7 stored, never queried;
  - 8 and 12 not met;
  - 9 and 11 partly met.
- **D-index:** uses the F17-A statuses, labelled as the auditor's.
- **New limitations:** 12 (credential incidents) and 13 (teardown overrun).

### Final report
- A results summary table, organised by category.
- Every PENDING-LIVE marker replaced.
- §13 independent scaling labelled design only.
- §16 security labelled "designed, not live-verified".
- §24 cost: stayed within the bound, but the schedule overran to 03:03.
- §21 lists all 8 Phase 14 failures and incidents.
- §20 cost labelled provisional (about USD 6-7).

### Other documents
- **Threat model:** new §5, credential incidents C1-C4.
- **Runbook:** new §8, defects and the manual workarounds used.
- **Demo script:** segments 1-7, each with commands, expected output and narration; path A labelled PLACEHOLDER throughout.

## Commands

- **Validation:**
  - `bash .claude/hooks/validate-agent-files.sh`: 0 failures, 2 notes.
  - `bash .claude/hooks/guard-selftest.sh`: 293 passed, 0 failed, 0 skipped.
- **Link check:** 300 links, 5 broken. All 5 point to `phase-17/verification/fresh-clone-check.md`, which was not written yet.
- **Assignment hash:** unchanged.
- **Guard B6 block:** a python heredoc that named a constitutional file. It was not retried; the same edits were made with Edit.
- **Test results:** `sbt check` was not run, because only non-relevant Markdown changed.

## Assumptions

- Corrected row citations: DynamoDB is H14-43 (not H14-47); activation and the 432 vectors are H14-54 (not H14-58).
- The `cleanup.sh` defect has no owner named in the register. The report attributes it to infra-engineer under the ownership map.

## RISKS: unsupported claims, labelled in the docs

- The entity-link load result is unknown (H14-50).
- The Spark manifest's 29,300 Neptune records vs the loader's 255,699 total records is unexplained, labelled [unverified].
- The ECS cause is inferred, not verified.
- The cost is provisional.
- The Titan price is unverified.
- The CloudTrail check is not recorded.
- The "about 5 h 20 min" billing duration is the agent's own arithmetic.

## Manual action required

- Human: the email, the tag and the video.
- Orchestrator: write `fresh-clone-check.md`.
- Optional: a documentation follow-up to link the incident and release records once they exist.

**BLOCKED-ON OWNER:** none
**BLOCKED-ON EVIDENCE:** none

**NEXT GATE:** incident-responder, then deploy-engineer, then the code-reviewer re-review, then §8.2 `sbt -batch check`, then the final human review.
