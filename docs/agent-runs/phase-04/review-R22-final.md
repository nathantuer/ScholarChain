# R22: final code-reviewer confirmation of HX5, HX6 and TE1b (2026-11-15)

Work order: `work-order-R22-final-confirmation.md`. Five read-only code-reviewer instances, one per slice, ran in parallel with a 45-minute budget each under one sleep-proof timer. No editing agent ran. The marker was current (HX6 orchestrator check `54b0ae1d…0248e62`).

**The timer fired before any slice had reported.** The orchestrator checked in with all five (§8.3) and asked for immediate reports.

## F2: HadoopDriver, the early threshold check, and their tests. COMPLETE, APPROVE (0 BLOCKER, 0 MAJOR, 1 MINOR, 3 NIT; hadoop-engineer)

Verified:
- Exit 2 for usage errors and exit 1 for run failures, matching the Scaladoc and HADOOP.md.
- The threshold check (`HadoopPipeline.scala:302-303`) runs before the first write. The test pins the message and that no output exists, so it would fail on a revert.
- The setup tests go through the real `MentionTeamsReducer.setup` and `BlockingMapper.setup`.
- R21 M3-NIT-3, M6-NIT-1 and the setup part of M1-NIT-3 are closed.

| ID | Severity | File:line | Finding |
|---|---|---|---|
| F2-MINOR-1 | MINOR | `HadoopDriverSuite.scala:12, 55-58`; `HadoopDriver.scala:66-74` | The "malformed `--input` exits 1" test never reaches the input check. The config file is missing, and the config is loaded first, so the test exercises the config failure instead. The code is correct but this path is untested. Fix: write a valid config into the temp directory, then assert exit 1 and the `malformed --input` message. |
| F2-NIT-1 | NIT | `HadoopDriver.scala:76-79` | A malformed `--started-at` (documented to exit 1) is untested. |
| F2-NIT-2 | NIT | `HadoopDriver.scala:44` | An option in a value position (`--input --config …`) is not caught as a usage error; it ends in exit 1 instead of 2. The docs make no claim about this case. |
| F2-NIT-3 | NIT | `MentionTeamsMapperSuite.scala:135-140` | For the job 4 mapper under refine, the threshold value 1 is not tested. The shared reader's handling of 1 is tested elsewhere. |

## F1: RefineJob HX5 changes. COMPLETE, APPROVE (0 BLOCKER, 0 MAJOR, 0 MINOR, 1 NIT)

- **M6-MINOR-1 is closed.** The merge fails when the level-2 key sets differ, compared as sorted distinct sets (`RefineJob.scala:588-597`). The shuffle key guarantees that copies arrive next to each other. The `n2` backstop is kept, and its claim is narrowed.
- **The new tests would fail on a revert** (reasoned from the code). The counterexample's valid-form counters match the code.
- **`countAndTop` gives the same results as the old fold** (reasoned; the old code could not be read). The 1000-report test covers the trim, the maxima and the tie order.
- **F1-NIT-1** (`RefineJob.scala:598-600`): after the equality check, the union of `l2Keys` is redundant. A comment would make that clear.

## F3: HX6 DblpRecordParser. COMPLETE, APPROVE (0 BLOCKER, 0 MAJOR, 2 MINOR, 1 NIT)

- **D1 and D2 are fixed at the root.** The title is no longer parsed from raw XML with a regex; `normalizedTitle` now comes from the StAX text through `titleNormalizationInput`.
- **Entities are decoded exactly once**, confirmed against core `TextNormalization.title`.
- **The tests would fail on a revert.**
- **The sample-equivalence test is not vacuous.** It needs more than 100 comparisons, 34 sample titles contain `&` or markup, and its encoding matches production.
- **Other parser fields are unaffected.**

| ID | Severity | File:line | Finding |
|---|---|---|---|
| F3-MINOR-1 | MINOR | `BlockingJob.scala:346-347`; `TextNormalization.scala:277, 290, 308` | This code predates HX6 and HX6 did not touch it. Job 4 builds its title keys from the stored `w.title` through core's title rule. That rule strips tags and decodes entities again, which is right for OpenAlex and Crossref but decodes DBLP titles twice. Example: XML `&lt;b&gt;` is stored as the text `<b>`, and the keys then drop `b`. So for DBLP titles with escaped markup or entities, the blocking keys differ from `normalizedTitle`. The reviewer asks whether this is in scope for Phase 4. |
| F3-MINOR-2 | MINOR | `HX6TitleSuite.scala:106, 128-129` | The old-path reconstruction in the test could not be checked against the code before HX6 (no git access). It is backed by the HX6 report and the pinned digests. |
| F3-NIT-1 | NIT | `DblpRecordParser.scala:124`; `HX6TitleSuite.scala:40` | The comment says the result "normalizes exactly the stored title". That is only true for literal text; reword it. |

## F4: TE1b adversarial suite. COMPLETE, APPROVE (0 BLOCKER, 0 MAJOR, 2 MINOR, 4 NIT; owner test-engineer)

All six README categories have real coverage. The assertions are exact. The Unicode and BOM fixtures really contain the hard characters (checked by searching for the code points). The suite is deterministic and uses only temp directories. The D1/D2 tests failed before HX6.

| ID | Severity | File:line | Finding |
|---|---|---|---|
| F4-MINOR-1 | MINOR | `HadoopAdversarialSuite.scala:72-78` | The test calls the internal `DblpXmlInputFormat.getSplits` directly, but only to check its own setup. Prefer deriving the split count from the file size. |
| F4-MINOR-2 | MINOR | `HadoopAdversarialSuite.scala:317-318, 338` | Some `>= 1` assertions could be exact, because the fixtures are fully known. |
| F4-NIT-1 | NIT | `AdversarialFixtures.scala:454-458` | The MALFORMED_KEY record's real ID is `X12345`, but the no-partial-record check looks for `X1`. |
| F4-NIT-2 | NIT | `HadoopAdversarialSuite.scala:224-225` | The `contains` check is redundant with the exact count at `:243-247`. |
| F4-NIT-3 | NIT | `AdversarialFixtures.scala:52` | `esc` does nothing. |
| F4-NIT-4 | NIT | `HadoopAdversarialSuite.scala:81-88` | The straddle count is slightly off for duplicated text. The `> 10` check is not affected. |

## F5: HADOOP.md HX5/HX6 docs. STATUS FAILED (overrun), partial verdict REQUEST-CHANGES (0 BLOCKER, 0 MAJOR, 1 MINOR, 2 NIT; hadoop-engineer)

**Verified against the code:**
- The `outputs` sentence, apart from F5-MINOR-1 below.
- The key-grammar table. This closes M4-MINOR-2.
- The `run-manifests` pointer (M4-NIT-2).
- The refine guards (M6-MINOR-1, doc side).
- The threshold text (M6-NIT-1 and M6-NIT-2, doc side).
- The driver exit codes.
- The `countAndTop` bound, on the code side only.

| ID | Severity | File:line | Finding |
|---|---|---|---|
| F5-MINOR-1 | MINOR | `HADOOP.md:2219-2222`; `HadoopPipeline.scala:83-116, 654-674, 677`; `HadoopDriver.scala:115` | The doc says the manifest reaches "the report" (`counters.json`) as `manifestPath`. `RunReport` has no such field; the path reaches only `PipelineResult` and the driver's printed summary. M4-MINOR-1 therefore stays open. Fix: correct the wording, or add the field (a behaviour change, with tests). |
| F5-NIT-1 | NIT | `HADOOP.md:1778-1780` | "The driver also refuses a threshold below 2" should say "the pipeline". The check is in `runUnsafe` and covers every caller. |
| F5-NIT-2 | NIT | `HADOOP.md:2219` | "Its content reaches `counters.json` as `largestTeam`" is too broad. Only the largest team and the summed `teams` reach it. |

**Not verified:**
- The HX6 title bullet (`HADOOP.md:192-204`) against `DblpRecordParser`.
- M5-NIT-2 (wording of the label diagnostic).
- M5-NIT-3 (`maxRecordBytes >= 64`), seen in grep only.
- The `countAndTop` doc lines.

## Consolidated

Every slice ran about 58 min against the 45-min budget. The timer fired with no reports; F1-F4 had finished their questions and reported when told to stop.

| Slice | Status | Verdict | MINOR | NIT |
|---|---|---|---|---|
| F1 RefineJob (HX5) | COMPLETE | APPROVE | 0 | 1 |
| F2 Driver and pipeline (HX5) | COMPLETE | APPROVE | 1 | 3 |
| F3 DBLP title fix (HX6) | COMPLETE | APPROVE | 2 | 1 |
| F4 Adversarial suite (TE1b) | COMPLETE | APPROVE | 2 | 4 |
| F5 HADOOP.md (HX5/HX6) | FAILED (overrun) | REQUEST-CHANGES (partial) | 1 | 2 |

No BLOCKER or MAJOR in any slice.

Open items for the human:
- **F3-MINOR-1:** DBLP blocking title keys decode the stored, already-decoded title a second time. This is older behaviour, and the scope decision is the human's.
- **F5-MINOR-1:** the `manifestPath` wording.
- **F2-MINOR-1:** the malformed `--input` exit path is untested.
- **F4 MINORs:** owned by test-engineer.
- **F5 items not verified** (see the F5 section above).

Under §8.3, the human is asked before another agent starts on these paths.
