# Re-review R-ER-B1-3 (code-reviewer, read-only), 2026-11-17

**Verdict: APPROVE.** ER-B1, as repaired, may go on to ER-B2. This is an AI verdict, not human acceptance; the human match-policy review is still open.

There are no BLOCKER or MAJOR findings. All R-ER-B1-2 findings are resolved. MINOR-E is resolved with a documented residual: the hand-maintained descriptor lines.

## Special checks

1. **No path to an ACCEPTED that O8 or O9 forbids came back through MINOR-C.**
   - On the researcher path, a single-valued SAME always ends on the exact path, as ACCEPTED or CONFLICT (`ExactPolicy.scala:68-73, 127, 139-140, 154`; `Pipeline.scala:261`).
   - So on the probabilistic researcher path, `exactId.*` is only 0, -1 or omitted.
   - MINOR-C in practice restores DIFFERENT (-1) values, which can only lower scores.
2. **DB-W1, DB-M1 and DB-M2 mean the same as before the refactor**, checked against ER.md §10.2 and the behaviour tests. The reviewer had no textual diff.
3. **Tests match their names**, except NIT-B.
4. **ER.md matches the code**, except MINOR-F and NIT-C.

## New findings (owner: entity-resolution-engineer; carried into ER-B2)

- **MINOR-F:** ER.md:398-400 says the repair "changed no rule outcome". In fact, MINOR-C changes feature values: DIFFERENT is kept, so scores can move between REJECTED, UNRESOLVED and the band, but never to ACCEPTED. The ER-B1R4 record overstated the opposite. The orchestrator annotated it.
- **MINOR-G:** the invariant that a single-valued researcher SAME never reaches the probabilistic path has no pipeline test. Needed: pipeline tests for ORCID {A, A-url} against {A}, and {A, invalid} against {A}, each giving an exact-id ACCEPTED.
- **NIT-B:** `PipelineRulesSuite.scala:255` should assert `== -1.0`.
- **NIT-C:** the ER.md descriptor notes leave out `pipeline.dbA1` and `pipeline.exactId.multiValued`. The `multiValued=omit` line did not change with MINOR-C. ER.md:17 does not summarize all of `er-pipeline-v1`.

## New policy questions for the human

1. **Multi-valued omission scope:** all namespaces, or only single-valued ones, as ExactPolicy does?
2. **Multi-valued researcher SAME as evidence:** should a multi-valued SAME, such as ORCID {A,B} against {A}, count as non-name evidence? Today it does not, and the `exactId.*` clause in the name-only check never applies on the researcher path.
3. **"Special" and "issue":** should these words be on the generic-title list?
