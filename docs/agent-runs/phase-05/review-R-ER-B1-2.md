# Re-review R-ER-B1-2 (code-reviewer, read-only), 2026-11-16

**Verdict: REQUEST-CHANGES.** This is an AI verdict, not human acceptance.

- **No path to ACCEPTED that O8 or O9 forbids remains.** The exact path, DB-A1, the hard caps, the soft caps, INSUFFICIENT_EVIDENCE and the verified links were all traced.
- **Earlier findings:** all R-ER-B1 findings are resolved, except MINOR-3, which is partly resolved (see MINOR-E).

## New findings (owner: entity-resolution-engineer)

### MAJOR

**MAJOR-A.** No test exercises `isGenericTitle`, `titleTokens`, `GenericTitleWords` or `genericWorkPair` (PipelineRules.scala:97-102). Every generic test title has one token, so it already fails the 4-token minimum. A broken `isGenericTitle` would pass all 166 tests.

Needed tests:
- a title of at least 4 tokens whose first word is generic gets no DB-W1 and is capped;
- the same title without the generic word, as a control;
- the stopword boundary ("The Analysis of Graphs" = 2 tokens).

### MINOR

- **MINOR-A:** `hasNonNameEvidence` treats any value above 0 as non-name evidence (PipelineRules.scala:140-142). One shared affiliation word therefore lifts the cap, and name evidence drives the accept. This is policy question 1. The behaviour has no unit test.
- **MINOR-B:** the MAJOR-1 tests use "Wei Wang" and "Li Wang". Those given names are incompatible, so DB-M1 could never fire, and the DB-M1 spread is untested. Needed: the same name on both "Preface" works.
- **MINOR-C:** multi-valued detection counts raw values (Features.scala:317-318), while ExactPolicy uses normalized valid values. Two spellings of one ID, or a valid plus an invalid value, therefore count as multi-valued. That drops SAME and DIFFERENT evidence and contradicts ER.md:455-457.
- **MINOR-D:** two end-to-end tests are missing:
  - the pipeline with ORCID {A,B} against {A} and strong name evidence should end UNRESOLVED;
  - a name-only pair in the band should stay LLM_ELIGIBLE.
- **MINOR-E:** some outcome-changing rules are outside the digest:
  - the DB-W1, DB-M1 and DB-M2 conditions;
  - the MENTION_PERSON_RECORD deferral;
  - `SharedCoauthorCap`, `YearDistanceCap` and `AffiliationStopwords`.

  The genericWork and nonNameEvidence lines are descriptions, so a logic change in them leaves the digest unchanged.

### NIT

**NIT-A:** ER.md:17 and :723-724 say `er-pipeline-v1` is on every pipeline decision. Exact-path records do not carry it.

## Risk

The ER-D work order does not carry the O8 binding on the LLM path (ER.md §10.5). The orchestrator amended it on 2026-11-16.

## Policy questions for the human

1. **Name-only cap:** should the non-name evidence that lifts it need a minimum strength?
2. **Capped accepts:** may they go to the LLM? Today only in-band pairs are LLM_ELIGIBLE.
3. **Generic-work cap:** ratify the R3a extension of O9 Q3, under which generic pairs may be LLM_ELIGIBLE.
4. **Generic titles:** the list's content, the first-token rule, the 4-token minimum and the stopwords.
5. **Unparsable work-author names** count as disagreement (0), not as missing.
6. **Multi-valued omission** also drops DIFFERENT evidence. Should it be limited to SAME?
7. **Author order** counts as name-only evidence, which is stricter than the O9 Q4 list. Confirm.
8. **LLM budget:** 5,288 LLM_ELIGIBLE pairs, against ER-D's budget.
9. **Carried over:**
   - X3 sufficiency;
   - the DB-A1 placement;
   - INSUFFICIENT_EVIDENCE;
   - Q5, Q2 and Q6;
   - the DP-1 thresholds;
   - the MINOR-4 Hadoop provenance assumption.
