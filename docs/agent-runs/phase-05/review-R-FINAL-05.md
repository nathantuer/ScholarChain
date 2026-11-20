# Final review R-FINAL-05 (code-reviewer, read-only), 2026-11-19

Archived by the orchestrator from the reviewer's hand-back. This is an AI verdict, not human acceptance.

**Verdict: APPROVE.** There is no leakage from evaluation labels into matching logic, and no BLOCKER or MAJOR stands against accepting Phase 5 under H27 Option B. 1 MINOR (fixed), 3 NITs.

The reviewer relied on the orchestrator's check: exit 0, ER 635, marker `5841f047…6bfb`. The labels file was not opened.

## (1) Leakage gate (README Phase 5): passed

- **Containment.** `Labels`, `EvaluateRun` and the gold-set paths are referenced only inside `eval/` and the tests. Outside eval there are only `QueueRun.scala:154,172` output-path refusal guards. The labels are on the test classpath only (`build.sbt:263-274`).
- **Matching-path reads.** The matching path reads only:
  - the curated inputs;
  - the `mc1:` target list, which refuses a `labels` segment (`ResolveRun.scala:253-262`);
  - the settings file;
  - the cache, provenance and journal stores;
  - the bundled resources.

  The base run supplies only an ID and hashes.
- **`LeakageGuardSuite`.** The source scan (:74-94) and the bytecode scan (:96-107) cover every main file outside eval, with checks against a vacuous pass and a planted-reference detection.
- **LLM prompt inputs.** Only curated side evidence and the decision's own features go into the prompt (`Adjudication.scala:108-115, 579-584`).
- **Thresholds.** They are literals, and their digest was pinned before any labels existed (`ScoringPolicy.scala:136-197`, `ScoringFeatureSuite.scala:119-124`). The sensitivity analysis is report-only.
- **`QueueLlmBandList`.** It selects by primary stratum and sendability, never by labels.

## (2) Acceptance readiness: no BLOCKER or MAJOR

- No secrets.
- No private paths or the username in `modules/**` or `datasets/**`.
- No queue personal-data files in the repository.
- The pinned tests for stable IDs and the policy pass.
- The ER-I1 changes were spot-checked.

## Findings

- **MINOR-1.** A real private root path at `progress-ledger.md:502`. **Fixed by the orchestrator:** replaced with `<private queue root>`.
- **NIT-1.** One public researcher ORCID and its OpenAlex A ID, from CC0 or public metadata, appear in ER.md:1255 and in 3 phase-05 reports. These are not queue files, so P3 does not apply. Flagged for the human before committing.
- **NIT-2.** The guards do not scan main resources. The reviewer read all three manually, and they are clean. Optional.
- **NIT-3.** `QueueLlmBandList` has no labels-segment check on its input path. Small risk; the human runs it. Optional.

## Orchestrator disposition

Accepted. NIT-2 and NIT-3 are deferred; NIT-1 is the human's choice. No further review loop.
