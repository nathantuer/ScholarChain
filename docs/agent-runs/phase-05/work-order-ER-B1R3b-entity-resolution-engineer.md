# Work order ER-B1R3b: entity-resolution-engineer, ER.md corrections, remaining review items and the real-data trial run

**Approved by the human 2026-11-16 (H15).** It runs **after** ER-B1R3a has been reported and checked by the orchestrator. Owner: entity-resolution-engineer, the only editing agent running.

## Rules

- **Budget: 60 minutes wall-clock, hard. Stop at the limit rather than overrun.**
  - Run `date` at the start and after every 3 edits.
  - **At 40 minutes, stop editing** and start the final check.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools only. Never write any `gold-set/labels/` path. Make no Bash file writes.
- **Off limits:** no network, no AWS, no new dependency. Do not stage, commit or push. Report guard blocks verbatim and never retry them. Keep Markdown and `.*` out of Bash command text.
- Run outputs go only under the scratchpad.

## Read first

- `review-R-ER-B1.md`.
- `ER-B1R2-report-and-verification.md`.
- The ER-B1R3a report and verification record.
- `decision-register.md` O8, O9 and H15.
- `ER.md`.

## Items

1. **MINOR-6:**
   - isolate the DB-M1 position test, so that only the position differs;
   - test that a suffix of -1 blocks DB-M1;
   - assert X3 on the MENTION_PERSON_RECORD decision.
   - Also NIT-3.
2. **ER.md:** bring it in line with the code:
   - §8 and its digest;
   - §8.2;
   - §9 (MINOR-7: the exact path also writes UNRESOLVED for MENTION_PERSON_RECORD);
   - §10.2 (the DB-W1 guard and the generic-title rule);
   - §10.3;
   - §10.5 (O8 binds the LLM path; the codes `SCORE_ACCEPT_CAPPED` and `SCORE_LLM_BAND_CAPPED`);
   - §10.7 (correct ER.md:562: name and suffix evidence is capped by NAME_ONLY_EVIDENCE; GENERIC_OR_SHORT_WORK_EVIDENCE);
   - `er-pipeline-v1` and its canonical lines;
   - the MINOR-4 assumption;
   - the MINOR-5 choice;
   - NIT-5: the same `sw1` with the same position is the same `am1`;
   - mark every O9 rule as **interim, pending the human policy review**.
3. **Trial run:** run `InspectRun` on HP5 run A and report:
   - the path × outcome counts;
   - the reason counts: NAME_ONLY_EVIDENCE, GENERIC_OR_SHORT_WORK_EVIDENCE, the DB-W1 guard misses, `SCORE_ACCEPT_CAPPED`, `SCORE_LLM_BAND_CAPPED`, LLM_ELIGIBLE and MISSING_EXACT_ID_MULTI_VALUED;
   - the `differingDuplicates` counts;
   - a comparison with the ER-B1R smoke counts (`ER-B1-report-and-verification.md`).

   Scratchpad `<scratchpad>`, input `p5-real-run-a`, Hadoop run `run1:5a1e3c00-0000-4000-8000-000000000005`. Commit nothing.

## Validate

Run the final check once:

```
sbt -batch check > <scratchpad>/er-b1r3b-check.log 2>&1; echo "sbt exit=$?"
```

Use the Bash timeout of 600000 ms. If the harness moves the check to the background, wait for its completion notice, read the log result and the hash, and report straight away.

## Report

The §7 report contract, plus:
- the item table;
- the trial counts and the comparison;
- the test counts;
- the check result.
