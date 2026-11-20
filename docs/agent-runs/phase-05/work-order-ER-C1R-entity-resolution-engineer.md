# Work order ER-C1R: entity-resolution-engineer, repair of review R-ER-C1

**Authority:** the human-approved review and repair process (`prompt.md`; H15). Interim answers: O11. Owner: entity-resolution-engineer, the only editing agent running.

**Scope:** only the R-ER-C1 findings (`review-R-ER-C1.md`), as O11 resolves them. **Do not change the `sr1:` or `r1:` formulas** (DP-5 is the human's decision). Pairwise decisions from `Pipeline.decideAll` must not change.

## Rules

- **Budget: 60 minutes wall-clock, hard. Stop at the limit rather than overrun.**
  - Run `date` at the start and after every 3 edits.
  - **At 40 minutes, stop editing** and start the final check. Report what is done and not done.
  - Work in item order. Run `sbt -batch "entityResolution/test"` after item 2, after item 4, and after item 6.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools only. Never write any `gold-set/labels/` path. Make no Bash file writes.
- **Off limits:** no network, no AWS, no new dependency. Do not stage, commit or push. No stray sbt commands. Report guard blocks and permission denials verbatim and never retry them. Keep Markdown and glob words out of Bash command text.
- **No core contract change.** Return BLOCKED-ON domain-engineer if one would be needed.
- **Scratchpad:** `<scratchpad>`.
- If the harness moves the final check to the background, wait for its completion notice, then read the log result and the markTestRun hash and report immediately.

## Items (priority order)

1. **BLOCKER-1 (O11 Q3):** check that `researcherId` is unique across all canonical researchers. On a duplicate, `build` (and later the runner) returns a Left listing the colliding clusters and their anchors.
   - Tests:
     - two unjoined clusters sharing OpenAlex A100 (the exact-CONFLICT case) give a Left;
     - two unjoined clusters, each with ORCID X and a verified edge, give a Left;
     - the control: distinct anchors give a Right.
2. **BLOCKER-2 (O11):** the cluster check refuses any merge after which a single-valued authoritative namespace would hold two or more distinct values in the cluster.
   - Correct ER.md §12.3 and :265-266 and :966-968.
   - Tests:
     - m1 {X}, m2 {X, Y}, m3 {Y} never yields a cluster with X and Y;
     - the real multi-valued {A1, A2} against {A2} case (MINOR-1).
3. **MAJOR-1 (O11 Q5):** after work clustering, rewrite every DB-M1 decision whose cited work-link `md1:` was refused:
   - outcome UNRESOLVED;
   - rule `er-cluster-v1:link-refused`;
   - reason `CLUSTER_LINK_REFUSED`;
   - `state:candidate`;
   - the refused link cited.

   It is not an edge.
   - Test: the chain scenario plus an "Ann Lee" mention pair across b and c ends in no merge, and the decision is UNRESOLVED.
4. **MAJOR-3 (O11 Q6):** researcher clustering runs after work clustering. Same-work co-authors are detected by `sw1:`, by `AuthorMention.workId`, or by the same work cluster at different positions.
   - Test: DBLP P against OpenAlex P' homonymous co-authors at positions 1 and 3, with the works linked, give no merge.
   - Document the dependence on the unverified source-work fallback.
5. **MAJOR-4 (O11 Q2):** the edge tie-break is the canonical (sourceId, targetId) pair instead of `decisionId`.
   - Test: the same inputs under two different run IDs give identical cluster membership and identical researcher IDs.
   - Fix the ER.md stability claim.
6. **MAJOR-2:** `r1:` is decided on every ACCEPTED decision with both sides in the cluster, applied or redundant. Provenance cites them too (NIT-5).
   - Test: the a(X), b, c(X) case with the exact edge redundant still gives `r1:`.
7. **MINOR-2..5, NIT-1, NIT-4:**
   - amend ER.md R5;
   - document MINOR-3, and keep the original score as a reason code `ORIGINAL_SCORE:<v>` if that is simple;
   - add a duplicate-input-records test;
   - de-duplicate the returned decisions;
   - add a mode-set failure test if simple.
   - NIT-2: document only.

## Validate

1. `sbt -batch "entityResolution/test"`.
2. Run once:

   ```
   sbt -batch check > <scratchpad>/er-c1r-check.log 2>&1; echo "sbt exit=$?"
   ```

   Use the Bash timeout of 600000 ms.

## Report

The §7 report contract, plus:
- a finding-by-finding table with test names;
- the test counts;
- the check result.
