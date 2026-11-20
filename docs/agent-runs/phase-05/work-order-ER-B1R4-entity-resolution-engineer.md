# Work order ER-B1R4: entity-resolution-engineer, repair of re-review R-ER-B1-2

**Authority:** H15 (the ER-B1 repair through the established review and repair process). The interim O9 rules apply. Owner: entity-resolution-engineer, the only editing agent running.

**Scope:** only the R-ER-B1-2 findings (`review-R-ER-B1-2.md`). **No policy value or rule changes**, except MINOR-C, a correctness fix aligning with ExactPolicy, and the digest coverage (MINOR-E). MINOR-A is a policy question: pin the current behaviour with tests; do not change it.

## Rules

- **Budget: 45 minutes wall-clock, hard. Stop at the limit rather than overrun.**
  - Run `date` at the start and after every 3 edits.
  - **At 25 minutes, stop editing** and start the final check.
  - Work in item order. Run `sbt -batch "entityResolution/test"` after item 1, and again after item 4.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools only. Never write any `gold-set/labels/` path. Make no Bash file writes.
- **Off limits:** no network, no AWS, no new dependency. Do not stage, commit or push. Report guard blocks verbatim and never retry them. Keep Markdown and `.*` out of Bash command text. No stray sbt commands.

## Items (priority order)

1. **MAJOR-A** (required). Tests that exercise the generic-title list and the stopwords:
   - "Preface to the Special Issue on Graph Algorithms" (at least 4 tokens, generic first word): no DB-W1, a guard-miss code, and capped under a high work bias;
   - the control without the generic word: DB-W1 or not capped;
   - the stopword boundary: "The Analysis of Graphs" counts 2 tokens and fails the minimum;
   - direct unit tests of `isGenericTitle`, `titleTokens` and `genericWorkPair`.
2. **MINOR-B.** The same name ("Wei Wang" on both) on the two single-author "Preface" works gives no DB-M1 and no ACCEPTED.
3. **MINOR-D.** End-to-end:
   - ORCID {A,B} against {A}, with strong name evidence, ends UNRESOLVED;
   - a name-only pair in the band stays LLM_ELIGIBLE.
4. **MINOR-A** (tests only). Pin `hasNonNameEvidence`:
   - affiliation-only, coauthor-only and exactId = 1 each lift the cap;
   - 0.0 values do not.
   - Add an ER.md note that the threshold is "any value above 0", pending the human's decision.
5. **MINOR-C.** Detect multi-valued namespaces on normalized, valid values, as ExactPolicy does. Test two spellings of one ORCID, and one valid plus one invalid value.
6. **MINOR-E.** Bring the remaining outcome-changing parameters into the digest's canonical lines:
   - the DB-W1, DB-M1 and DB-M2 conditions, as stable descriptors plus their parameters;
   - the MENTION_PERSON_RECORD deferral;
   - `SharedCoauthorCap`, `YearDistanceCap` and the affiliation stopword list (or its sha256).

   Re-pin the digest, report the old and new values, and update ER.md §8.3 and §10.8.
7. **NIT-A.** Make ER.md accurate about which records carry `er-pipeline-v1`. Documentation only.

## Validate

Run the final check once:

```
sbt -batch check > <scratchpad>/er-b1r4-check.log 2>&1; echo "sbt exit=$?"
```

Use the Bash timeout of 600000 ms. If the harness moves the check to the background, wait for the completion notice, read the log result line and the markTestRun hash, and report immediately.

## Report

The §7 report contract, plus:
- the item table with test names;
- the old and new digests;
- the test counts;
- the check result.
