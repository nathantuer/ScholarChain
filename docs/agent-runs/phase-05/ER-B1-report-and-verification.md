# ER-B1 (with the ER-B1R completion): report and orchestrator verification

Assembled by the orchestrator. **An agent report plus an orchestrator check is not human acceptance.**

## Agent runs

| Run | Status | Wall clock | What it delivered |
|---|---|---|---|
| ER-B1 | FAILED (over budget, partial; not a code failure) | about 69 min | features `er-features-v1`; policy `er-v1` (digest `dbeda2e75922e16459ebc1a9f048d40705e3aeb7854d7a7aa274d24e5310bad0`); the `CuratedIndex` bibliography extension; the X3 state entry in the shared builder; NIT-R4, NIT-R5, NIT-R6, MINOR-R1 (docs); 10 tests |
| ER-B1R | COMPLETE | about 35 min | `Pipeline.decideAll`; rules DB-W1, DB-M1, DB-M2 and DB-A1; the probabilistic path; O8 caps; CONFLICT precedence; the rationale table (ER.md §10.7); the NIT-R3 check; `BibliographyLoadSuite`; `InspectRun` (a read-only inspection main); 33 tests |

### Files

All under `modules/entity-resolution/`. None is in a gold-set path, and nothing outside the module changed.

- **Created by ER-B1:**
  - `features/Similarity.scala`
  - `features/Features.scala`
  - `scoring/ScoringPolicy.scala`
  - `ScoringFeatureSuite.scala`
- **Created by ER-B1R:**
  - `decision/Pipeline.scala`
  - `tools/InspectRun.scala`
  - `PipelineFixtures.scala`
  - `PipelineSuite.scala`
  - `BibliographyLoadSuite.scala`
- **Modified:**
  - `input/CuratedIndex.scala`
  - `decision/ExactDecisions.scala`
  - `ExactDecisionSuite.scala` (one assertion: the `state:verified` entry)
  - `ScoringPolicy.scala` (comment-only, in ER-B1R)
  - `ER.md`

### Agent deviations

- ER-B1 started its full check in the background and reported before the check finished. It later finished with exit 0, hash `85bf7bd9…799d`.
- In ER-B1R the harness moved the agent's foreground check to the background after 180 s. The agent waited and observed exit 0 before it reported.
- Neither run wrote a file through Bash, and neither hit a guard block.

## Orchestrator verification (§8.2)

- **Path check:** `find -newer` against the work orders; the file list matches the reports. No sbt process was left before the check.
- **Command:** `sbt -batch check > <scratchpad>/orch-er-b1r-check.log 2>&1`, started 12:36:18 and finished 12:45:43 CST.
- **Result:** **exit 0**, total time 554 s (real 564 s).

| Suite | Passed | Failed |
|---|---|---|
| Python | 378 | 0 |
| core | 384 | 0 |
| hadoop | 257 | 0 |
| entity-resolution | 139 | 0 |
| tests | 34 | 0 |

- **Marker:** markTestRun wrote `inputs-sha256=eaa162d9931951ee19a57a0bf72415283137885b1e1ba7de6a3d998ae6bc3edf` over 348 files. This equals the agent's ER-B1R hash. The marker file was read afterwards with the Read tool; it shows the same hash and timestamp 2026-11-16T18:45:43Z.
- After a session interruption, the orchestrator confirmed that no file under `modules/` or `datasets/` had changed since the check, so the check was not rerun.

## Real-data observations (agent-reported, unlabeled, not quality metrics)

- **NIT-R3 on HP5 run A:** every identifier field value has a matching occurrence:
  - doi 1339/1339;
  - openalex-w 439/439;
  - orcid 2786/2786;
  - openalex-a 1781/1781.
- **Smoke run** (58,578 candidates):

  | Path | ACCEPTED | REJECTED | UNRESOLVED | CONFLICT |
  |---|---|---|---|---|
  | exact-id | 4,935 | — | — | 6 |
  | deterministic-bibliographic | 3,761 | 1,629 | — | — |
  | probabilistic | 1,518 | 40,488 | 6,241 | — |

  5,289 of the probabilistic UNRESOLVED are `LLM_ELIGIBLE`, which sizes DP-3. The orchestrator has not reproduced these counts; ER-B2's runner will reproduce them from a persisted run.

## Open for the human match-policy review

- O8.
- DB-A1 placed on the deterministic path.
- The `INSUFFICIENT_EVIDENCE` rule.
- The DB-W1 condition (surnames only) and the DB-M1 condition.
- The DB-M2 data-error caveat.
- Every `er-v1` value, which is a priori and untuned (ER.md §10.7).

## Next

The code-reviewer review R-ER-B1 (read-only), then ER-B2.
