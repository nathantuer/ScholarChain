# ER-B1R2: repair of R-ER-B1 (report and budget overrun)

Assembled by the orchestrator. This is not human acceptance.

- **Status: FAILED.** The run went over budget (§8.3 rule 3).
- **Timing:** started 19:15:07, check finished 20:34:25. The 55-minute stop point was 20:10 and the hard limit 20:30.
- **Stall:** the session stalled (watchdog) after the harness moved its final check to the background. The orchestrator resumed it for its report only, with no edits and no rerun allowed.

## Done

- **MAJOR-1:** the DB-W1 guard, in the new `scoring/PipelineRules.scala`, with 2 tests.
- **MAJOR-2:** the NAME_ONLY_EVIDENCE cap, with 1 test.
- **MINOR-3:** the `er-pipeline-v1` rules are in the digest.
  - Digest `dbeda2e7…bad0` became `aec03d0f72a2a75061cddf68225c5e83087aa5fc55184670891a83716ac995ee`.
- **NIT-1** and **NIT-2**.

## Code without tests

- **MINOR-1:** multi-valued omission.
- **MINOR-2:** the capped codes.
- **MINOR-4:** the fallback, documented as an assumption only.
- **MINOR-5:** `sources` are populated and cited.
- **MINOR-8:** mention identifiers and differing-duplicate counts.
- **NIT-4.**

## Not done

- **MAJOR-3:** the per-feature tests.
- **MINOR-6**, **MINOR-7**, **NIT-3** and **NIT-5**.
- **All ER.md corrections.** ER.md is now out of date with the code.
- **The smoke run.**

## Test changes

- The fixture title was changed to pass the new guard.
- The digest pin was updated.

## Residual risk found by the agent

The guarded "Preface" work pair can still be a probabilistic ACCEPTED (z ≈ 3.5, state candidate). It does not feed DB-M1. Item 1 of the ER-B1R3 draft covers it.

## Orchestrator checks

- **Path check:** `find -newer` on the work order lists 10 files, all under `modules/entity-resolution/`, plus the marker. That matches the report. No gold-set path, no sbt process left.
- **The agent's check log** (`er-b1r2-check.log`): `[success]`, 594 s. All suites passed:

  | Suite | Passed |
  |---|---|
  | Python | 378 |
  | core | 384 |
  | hadoop | 257 |
  | tests | 34 |
  | entity-resolution | 142 |

  markTestRun wrote `69dd778e23d94d638fc970749e7b0d29e091aac312c0c9899f404a2645b4bec1` over 349 files.
- **The orchestrator's own §8.2 check was not run.** The work is FAILED and is not being accepted; §8.2 applies before accepting a COMPLETE. It will run after the repair that completes this slice.

## Next

Per §8.3 rule 3, the human is asked before another agent starts on `modules/entity-resolution/**`. The draft is `work-order-ER-B1R3-entity-resolution-engineer.md`.
