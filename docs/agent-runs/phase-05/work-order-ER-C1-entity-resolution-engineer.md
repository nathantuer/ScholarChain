# Work order ER-C1: entity-resolution-engineer, clusters, the binding cluster-conflict check, canonical researchers

**Authorized by the human 2026-11-15** (`prompt.md` §2, §4 "ER-C"; H4, H11, H15). Owner: entity-resolution-engineer, the only editing agent running. It runs after ER-B2 was approved (R-ER-B2-2).

## Rules

- **Budget: 60 minutes wall-clock, hard. Stop at the limit rather than overrun.**
  - Run `date` at the start and after every 3 edits.
  - **At 40 minutes, stop editing** and start the final check.
  - Run `sbt -batch "entityResolution/test"` after item 1, after item 3, and after item 4.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools only. Never write any `gold-set/labels/` path. Make no Bash file writes.
- **Off limits:** no network, no AWS, no new dependency. Do not stage, commit or push. No stray sbt commands. Report guard blocks and permission denials verbatim and never retry them. Keep Markdown and glob words (`*`, `.*`) out of Bash command text.
- **No core contract change.** Use only existing core v1 records (`CanonicalResearcher`, `MatchDecision`, `StableIds`, `IdentityAnchor`). If a required record or field does not exist, stop that part and return BLOCKED-ON domain-engineer with the evidence; the orchestrator then completes DP-4 for the human.
- **Scratchpad:** `<scratchpad>`.
- If the harness moves the final check to the background, wait for its completion notice, then read the log result and the markTestRun hash and report immediately.

## Read first

- `ER.md`.
- `review-R-ER-AR.md` (MINOR-R1) and `review-R-ER-B2-2.md`.
- `decision-register.md` O1–O10 and H11.
- `decision-packages.md` DP-4.
- `CONTRACTS.md`:
  - lines 296-421: `sr1`/`r1` formulas, anchor ranking, and the stability limits on split, merge and PID gain;
  - 533: `CanonicalResearcher`;
  - 1457-1458: X3.
- `Records.scala:109-138`.

## Deliverables

1. **Cluster construction**, version `er-cluster-v1`. It is deterministic and separate for works and researchers.
   - Use union-find over ACCEPTED pairwise decisions only.
   - Process edges in a documented total order: verified before candidate (X3), then descending confidence, then `decisionId`.
   - The input is the `Vector[MatchDecision]` from `Pipeline.decideAll`, plus the `CuratedIndex`.
2. **Binding cluster-level conflict check** (MINOR-R1; README gate "exact ID conflicts do not silently merge"). An edge is **not applied** if the merged cluster would contain any of:
   - disjoint values of an authoritative single-valued namespace:
     - researcher: ORCID, OpenAlex A, Semantic Scholar author;
     - work: arXiv, OpenAlex W, Semantic Scholar paper and corpus;
     - document any DOI rule, given the versions caveat;
   - two mentions at different positions of the same work (co-authors);
   - any member of a K1 conflict group together with a member that disagrees in that group.

   A refused edge's pairwise decision is rewritten to **CONFLICT** before output, with:
   - rule `er-cluster-v1:cluster-conflict`;
   - reason codes `CLUSTER_CONFLICT` and `CLUSTER_CONFLICT_<NS>` (or `CLUSTER_CONFLICT_SAME_WORK`);
   - the other cluster members that caused it cited in provenance.

   The rewritten decision must pass the core validator; if `decisionId` (`md1`) semantics are affected, say how.

   Order dependence is resolved only by the documented edge order.

   **Required test,** the reviewer's chained two-key scenario:
   - a–b share DOI X;
   - b–c share OpenAlex W Y;
   - a has arXiv P1, and c has P2.

   No cluster may contain both a and c, and one of the edges becomes CONFLICT.
3. **Canonical researchers** (`CanonicalResearcher` v1):
   - Every author mention belongs to **exactly one** canonical researcher. Unresolved or unmatched mentions become **singletons**.
   - IDs follow the approved formulas exactly:
     - `sr1:` through `IdentityAnchor.select`;
     - `r1:orcid:<iD>` **only** when the cluster's ORCID is supported by a *verified* (X3) ACCEPTED exact-path decision. Otherwise use `sr1:`.
   - Fill `displayName`, `nameVariants`, `externalIds`, `mentionIds` and `institutionIds` deterministically, and document the rule.
   - Document the stability property.
4. **R-ER-B2-2 carry-overs:**
   - **MINOR-N1:** set the mode on the temporary directory before the move, inside the cleanup `Try`.
   - **NIT-N1:** drop the cast; use `toList`.
   - **NIT-N2:** make `beforeMove` `private[er]`.
   - **NIT-N4:** add the three tests listed in the review.
   - **NIT-N6:** move argument-path parsing inside error handling, so the run exits 2.
   - **NIT-N3** and **NIT-N5:** document only.
   - The decision part file on HP5 run A must stay unchanged.

## Tests (at least 20 new and meaningful)

- Transitive conflicts, both the single-key and the chained two-key cases.
- Co-authors from the same work never merge.
- Duplicate records.
- Stable IDs under permuted input.
- Unresolved mentions become singletons.
- The `r1:` versus `sr1:` rule.
- Every output record passes the core validator.
- The carry-overs.

## Validate

1. `sbt -batch "entityResolution/test"`.
2. The full check, once, at the end:

   ```
   sbt -batch check > <scratchpad>/er-c1-check.log 2>&1; echo "sbt exit=$?"
   ```

   Use the Bash timeout of 600000 ms.

**Runner integration and the real runs belong to ER-C2. Do not wire clusters into `ResolveRun` here.**

## Report

The §7 report contract, plus:
- the cluster algorithm and edge order;
- the conflict rules and reason codes;
- the ID rules;
- the test counts;
- the check result;
- every point that needs DP-4 or another owner.
