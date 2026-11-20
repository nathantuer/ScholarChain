# Work order ER-B1R2: entity-resolution-engineer, repair of review R-ER-B1

**Authorized by the human 2026-11-15** (`prompt.md`: "repairs"; Phase 5 resume instruction of 2026-11-16: "Address any blocking findings through the established review and repair process"). Owner: entity-resolution-engineer, the only editing agent running.

Repair only what review `review-R-ER-B1.md` found, applying the interim policy **O9** in `decision-register.md`. No new scope.

## Rules

- **Budget:** 75 minutes wall-clock, hard.
  - Run `date` at the start and after every 3-4 edits.
  - At 55 minutes, stop adding scope and validate.
  - When over budget, return FAILED or BLOCKED-ON with a done and not-done table.
- **Writes:** only `modules/entity-resolution/**`, **with the Edit or Write tools only**. Never write any `gold-set/labels/` path.
- **Off limits:** no network, no AWS, no new dependency. Do not stage, commit or push. Report guard blocks verbatim and never retry them. Keep Markdown and `.*` out of Bash command text. Leave no background process.

## Read first

- `review-R-ER-B1.md` (findings and policy questions).
- `decision-register.md` O8 and **O9**.
- `ER.md` §§8–10.
- `decision/Pipeline.scala`, `features/Features.scala`, `scoring/ScoringPolicy.scala`, `input/CuratedIndex.scala`.

## Repairs

1. **MAJOR-1 (O9 Q3):** DB-W1 title-specificity and author-count guard, with a documented generic-title list. Add negative tests:
   - single-author "Preface" records by two different Wangs give no DB-W1, and so no DB-M1;
   - a short title gives no DB-W1;
   - a positive control.
2. **MAJOR-2 (O9 Q4):**
   - Add the `NAME_ONLY_EVIDENCE` cap and pin the reviewer's case: "Wei Wang 0001" with the same venue gives z = 3.0, which becomes UNRESOLVED.
   - Correct ER.md:562 and §10.7.
3. **MAJOR-3:** per-feature tests for every feature the review lists — present, missing (omitted plus the reason code) and edge values. Include:
   - n = 1 and position > n;
   - stopword-only affiliations;
   - a team holding only the pair itself;
   - unparsable surnames;
   - supplementary Unicode characters.
4. **MINOR-1 (O9 Q8):** omit the exactId feature for a multi-valued namespace, with a test.
5. **MINOR-2 (O9 Q8):** capped pairs are never LLM_ELIGIBLE. A capped ACCEPTED must not keep `SCORE_ACCEPT` as if it were accepted: use a code that shows the cap, and document it. State in ER.md §10.5 that the LLM path is bound by O8. Add tests.
6. **MINOR-3:** give the pipeline rule set a version, for example `er-pipeline-v1` in `rulesFired`. Include it, the cap namespaces, INSUFFICIENT_EVIDENCE, NAME_ONLY_EVIDENCE and the DB-W1 guard parameters in the policy digest, and re-pin the digest. Report the old and new digests.
7. **MINOR-4:** document the `sourceWorkId` fallback, or remove it. Add DB-M1 and DB-M2 tests with authorships loaded.
8. **MINOR-5:** populate `FeatureVector.sources` with the stable IDs actually read, and cite them in the decision provenance where the core contract allows. Otherwise remove the field and document how the sw1 and am1 IDs resolve the inputs. Choose one and explain.
9. **MINOR-6:**
   - isolate the DB-M1 position test;
   - add the test that a suffix of -1 blocks DB-M1;
   - assert X3 on the MENTION_PERSON_RECORD decision.
10. **MINOR-7:** correct ER.md:449-450.
11. **MINOR-8:**
    - make `mentionIdentifiers` consistent with `Bibliography.mentions`, or document the gap and add a coverage counter;
    - report differing duplicates in `byKey` in `errors` or in coverage, like candidates.
12. **NIT-1..5.**

## Validate

1. `sbt -batch "entityResolution/test"`.
2. Re-run `InspectRun` on HP5 run A:
   - the scratchpad is `<scratchpad>`, data at `p5-real-run-a`, Hadoop run `run1:5a1e3c00-0000-4000-8000-000000000005`;
   - report the new path × outcome counts and the reason counts, including NAME_ONLY_EVIDENCE and the DB-W1 guard misses.
3. The full check, once, at the end:

   ```
   sbt -batch check > <scratchpad>/er-b1r2-check.log 2>&1; echo "sbt exit=$?"
   ```

   If the harness moves it to the background, wait for it to finish before reporting.

## Report

The §7 contract, plus:
- a finding-by-finding table with tests;
- the old and new digests;
- the smoke counts;
- the test counts;
- the check result: exit status, time and hash.
