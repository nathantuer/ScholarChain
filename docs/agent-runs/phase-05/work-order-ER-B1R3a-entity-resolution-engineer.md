# Work order ER-B1R3a: entity-resolution-engineer, R-ER-B1 correctness repairs and tests

**Approved by the human 2026-11-16 (H15).** It follows the ER-B1R2 overrun (§8.3 rule 3). The conservative interim policy O9 applies to this repair only, pending the human's final policy review. Owner: entity-resolution-engineer, the only editing agent running.

**Scope: correctness only.** ER.md, MINOR-6, NIT-3, NIT-5 and the trial run belong to ER-B1R3b; do not do them here. Do not change delivered code except where a failing new test shows a defect, and report every such defect.

## Rules

- **Budget: 60 minutes wall-clock, hard. Stop at the limit rather than overrun.**
  - Run `date` at the start and after every 3 edits.
  - **At 40 minutes, stop editing** and start the final check, even with items open, then report.
  - Work in item order.
- **Test early:**
  - run `sbt -batch "entityResolution/test"` after item 1;
  - run it again after each further 8–10 new tests.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools only. Never write any `gold-set/labels/` path. Make no Bash file writes.
- **Off limits:** no network, no AWS, no new dependency. Do not stage, commit or push. Report guard blocks verbatim and never retry them. Keep Markdown and `.*` out of Bash command text.

## Read first

- `review-R-ER-B1.md`.
- `ER-B1R2-report-and-verification.md`.
- `decision-register.md` O8, O9 and H15.
- `scoring/PipelineRules.scala`, `decision/Pipeline.scala`, `features/Features.scala`, `features/Similarity.scala`.
- `PipelineSuite.scala`, `PipelineFixtures.scala`, `ScoringFeatureSuite.scala`.

## Items (priority order)

1. **Generic-title gap on the probabilistic path (O9 Q3, extended; interim).** A work pair is capped on the probabilistic path at UNRESOLVED, reason `GENERIC_OR_SHORT_WORK_EVIDENCE`, when it fails the DB-W1 title guard or either work has fewer than 2 authors.
   - It may still be LLM_ELIGIBLE inside the band.
   - Add the cap to `PipelineRules.canonicalLines`, re-pin the digest, and report the old and new digests.
   - Test: the two single-author "Preface" records by two different Wangs give no ACCEPTED on any path.
   - Test: a specific, multi-author pair is not capped.
2. **MAJOR-3, per-feature tests** (present; missing = omitted plus its reason code; edge):
   - `order.positionEqual` and `relativePositionDistance`, including n = 1 and a position outside 1..n (NIT-4 code);
   - `affiliation.institutionJaccard` and `textTokenJaccard`, including stopword-only text, which counts as missing;
   - `venue.idEqual` and `nameTokenJaccard`;
   - `coauthor.*` when the team holds only the pair itself, which counts as missing;
   - the values of `title.tokenJaccard` and `levenshteinSimilarity`;
   - `work.authorCountRatio`;
   - surname agreement with unparsable names;
   - Jaro and Levenshtein on supplementary Unicode characters.
3. **Tests for the fixes ER-B1R2 left untested:**
   - MINOR-1: multi-valued omission gives `MISSING_EXACT_ID_MULTI_VALUED`;
   - MINOR-2: an O8 split cap and a DOI-version cap in the band give `SCORE_LLM_BAND_CAPPED` and never `LLM_ELIGIBLE`;
   - MINOR-4: DB-M1 and DB-M2 with authorships loaded;
   - MINOR-5: `sources` are cited in provenance;
   - MINOR-8: mention identifiers from `WorkRecord.authors`, and `differingDuplicates`.

## Validate

Run the final check once:

```
sbt -batch check > <scratchpad>/er-b1r3a-check.log 2>&1; echo "sbt exit=$?"
```

Use the Bash timeout of 600000 ms. If the harness moves the check to the background, wait for its completion notice, then read the log's `[success]` or `[error]` line and the markTestRun hash, and report straight away.

## Report

The §7 report contract, plus:
- the item table with test names;
- the old and new digests;
- any defects found;
- the test counts;
- the check result.
