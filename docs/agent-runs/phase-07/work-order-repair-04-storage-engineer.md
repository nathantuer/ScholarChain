# Work order repair-04: storage-engineer, R-P7-3 findings on EntityLinkLoader

Budget: 60 minutes. Write `modules/storage/**` only. Follow
`docs/agent-runs/phase-07/storage-common-rules.md`. No AWS calls, no Terraform, no Git writes.
Findings: `review-R-P7-3.md` (verdict APPROVE). Report with the `docs/agents.md` §7 contract.

Fix:

1. **MINOR-1:** validate that the researcher `orcid` property equals its core-normalized form
   (`ExternalIds.normalizeOrcid(o) == Right(o)`), rejecting otherwise before any write with a
   documented code; document in STORAGE.md §4.2 that `orcid:` keys hold the normalized hyphenated
   ORCID and callers must normalize before lookup. Test both.
2. **MINOR-2 (documentation only; do not change the behaviour):** document in STORAGE.md §4.2 and
   §15.2 that a Phase 6 run with any `MENTION_WITHOUT_WORK` or `MENTION_WITHOUT_RESEARCHER`
   integrity violation fails `load-entity-links` with `MENTION_WITHOUT_RESOLVES_TO`, that operators
   check the Phase 6 violation counters first, and that the policy is an open human decision before
   Phase 14.
3. **MINOR-3:** tests that reach `BLANK_ORCID`, the edge-level `IDENTITY_STATUS_MISMATCH` branch,
   and loader-level `INVALID_ENTITY_LINK` (or, if `INVALID_ENTITY_LINK` is unreachable after
   validation, remove the dead branch and say so).
4. **NIT-1:** put the researcher-node evidence group first when applying the evidence bound; test.
5. **NIT-2:** add `evidenceIdsOmitted` to the §4.2 attribute list; update the §3.9 heading (H7-1
   decided: option A, scoped deferral; Option C to be reconsidered before Phase 14); update the
   "H7-1 open" comment in `graph/NeptuneFileSets.scala` (comment only, no behaviour change).
6. **NIT-3:** sort rejected records by (reason, recordId) before the report is finished.
7. **NIT-5:** remove the unreachable branch and fix the misnamed test title.

Leave NIT-4, NIT-6 and NIT-7 open (recorded for later).

Validation: `sbt -batch storage/test` in the **foreground**, and report its exact totals. Do not run
the full `sbt -batch check` (the harness backgrounds commands over 180 s and kills them); the
orchestrator runs it. Keep Markdown and dot-before-glob patterns out of Bash command text (use Write
or Edit). A guard block is reported, never retried in another form.
