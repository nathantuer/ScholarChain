# Review R-ER-B1 (code-reviewer, read-only), 2026-11-16

**Verdict: REQUEST-CHANGES.** This is an AI review verdict, not human acceptance.

Scope:
- ER-B1 and ER-B1R: features, `er-v1`, `Pipeline`, `InspectRun`, and the `CuratedIndex` and `ExactDecisions` changes;
- the suites ScoringFeature, Pipeline, PipelineFixtures, BibliographyLoad and ExactDecision;
- ER.md §§8–10.

## Found correct (with evidence in the reviewer's report)

- **No silent merge:**
  - CONFLICT is never re-decided (Pipeline.scala:198-209).
  - A K1 group hit gives CONFLICT (ExactPolicy.scala:121-126, 154-162).
  - An ORCID DIFFERENT gives a verified REJECTED through DB-A1; an OpenAlex-A or S2-author DIFFERENT is capped.
  - A work DIFFERENT blocks DB-W1 and caps the score.
- **The DP-1 boundary convention** is exact (ScoringPolicy.scala:98-103). The invariant includes finiteness. Thresholds are tested at nextUp and nextDown, both in units and through the pipeline.
- **No NaN or Infinity is possible** from the features.
- **X3:** one state entry per decision. **Confidence:** the score on the probabilistic path, 1.0 elsewhere.
- **Determinism:** keys are summed in sorted order; output is sorted by decisionId; a shuffle test exists.
- **No DBLP-PID equality. No label leakage.** Writes stay inside the module.
- **Carry-overs:** MINOR-R1 (doc), NIT-R3, NIT-R4, NIT-R5 and NIT-R6 are done.

## Findings (owner: entity-resolution-engineer)

### MAJOR

- **MAJOR-1:** DB-W1 is a verified work link at confidence 1.0, with no guard on title specificity, author count or venue. Example: two single-author "Preface" records in the same year by two different authors surnamed Wang. The false link spreads to DB-M1. It contradicts ER.md:589, and no negative test exists.
- **MAJOR-2:** `er-v1` ACCEPTS on DBLP name-string evidence alone. Same name, same suffix "0001", the DBLP|DBLP prior and an equal venue give z = 3.0 and a score of 0.9526 ≥ 0.95. ER.md:562 claims this cannot happen. CONTRACTS.md:385-390 reserves this sufficiency question for the human (X3).
- **MAJOR-3:** the per-feature test requirement (present, missing, edge) is unmet for:
  - order.*;
  - affiliation.*;
  - venue.*;
  - coauthor.* when only the pair itself is on the team;
  - the title.* values;
  - work.authorCountRatio;
  - unparsable surnames;
  - Unicode supplementary characters in Jaro and Levenshtein.

### MINOR

- **MINOR-1:** a multi-valued authoritative SAME (ORCID {A,B} against {A}) still gets the full exactId weight on the probabilistic path. Name evidence alone then gives 0.989, ACCEPTED, which undercuts the MINOR-4 repair.
- **MINOR-2:** a capped ACCEPTED keeps `SCORE_ACCEPT`. Mid-band SPLIT_CAVEAT and DOI_VERSION_CAVEAT pairs are `LLM_ELIGIBLE`, but nothing binds ER-D to never ACCEPT them (O8).
- **MINOR-3:** pipeline rules (INSUFFICIENT_EVIDENCE, the cap, SplitNamespaces, the DB-A1 placement) change outcomes but are outside the version and the digest.
- **MINOR-4:** an undocumented `sourceWorkId` fallback from `provenance.sourceRecordIds.headOption` (Features.scala:69-75). Every DB-M1 and DB-M2 test uses the fallback, and none uses authorships.
- **MINOR-5:** `FeatureVector.sources` is always empty; the feature inputs are not cited (provenance, CLAUDE.md rule 6).
- **MINOR-6:** test names overclaim:
  - the DB-M1 position test also varies the name;
  - no test shows that a suffix of -1 blocks DB-M1;
  - X3 is not asserted on the MENTION_PERSON_RECORD UNRESOLVED decision.
- **MINOR-7:** ER.md:449-450 says the exact path writes only ACCEPTED or CONFLICT, but the exact path writes UNRESOLVED for MENTION_PERSON_RECORD.
- **MINOR-8:** `Bibliography.mentions` merges `WorkRecord.authors`, but `mentionIdentifiers` reads author-mentions only, so a missing ORCID can silence DB-A1. Differing duplicates in `byKey` are resolved silently.

### NIT

- **NIT-1:** a comment says "shorter", but the code divides by the longer list (Features.scala:363).
- **NIT-2:** a duplicate path literal in ExactDecisions.scala:104.
- **NIT-3:** an obscured Set expression (ScoringFeatureSuite.scala:144).
- **NIT-4:** the relativePositionDistance range assumes position ≤ authorCount.
- **NIT-5:** "or on the same sw1:" is not implemented or explained.

## Policy questions for the human (decisions, not defects)

1. O8, as implemented.
2. DB-A1 on the deterministic path. Should DB-M2 extend to linked works?
3. The DB-W1 condition: may generic or single-author titles be verified links?
4. May exact DBLP name + suffix + prior + venue reach ACCEPTED? (X3, CONTRACTS.md:389)
5. A one-sided DBLP suffix is treated as missing. CONTRACTS.md:390 calls these different names; it could be negative evidence.
6. The DB-M2 data caveat. An exact ORCID ACCEPTED wins over two positions on one paper.
7. INSUFFICIENT_EVIDENCE as a pipeline rule.
8. The multi-valued SAME weight. May capped or caveated pairs go to the LLM?
9. All `er-v1` values are a priori. DP-1 is pending.
