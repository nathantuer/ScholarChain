# Review R-ER-G3 (code-reviewer, read-only), 2026-11-19

Archived by the orchestrator from the reviewer's hand-back. This is an AI verdict, not human acceptance.

**Verdict: REQUEST-CHANGES.** 1 MAJOR, 3 MINOR. **Nothing blocks the paid live run.** MAJOR-1 blocks accepting a v3 evaluation for Phase 5. Fixing it needs no rerun of the live run.

The reviewer relied on the orchestrator's check: exit 0, ER 629, marker `00ae299c…3bfb`.

## Verified

1. **v3 recompute.**
   - The recompute uses the run's own `ResolveRun.resolveClusters`, the same `ConflictGroups.detect` and the same `DecisionContext`.
   - The adjudicated run must equal the recompute exactly in decisions, researchers, works and authorships.
   - Untargeted pre-cluster decisions must be byte-identical, and targeted ones are limited to the NIT-3 fields or a fallback.
   - Exceptions are refusals.
2. **Stable IDs and Phase 6 schemas are unchanged.** The new fields are additive only.
3. **The journal is correct.**
   - It is forced to disk before every send, including the retry. Cache hits are not journaled.
   - The cap takes the max of the cache, provenance and journal counts.
   - It fails closed, and no prompt or credential is written.
4. **A live call is impossible through the CLI** without `--adjudicate-only`, `--base-run` and the cap.
5. **LABELING.md faithfully matches H24 A1–A11.**
6. **The tests are meaningful:** real `ResolveRun` runs, formula `md1:` IDs, and five refusal cases.

## Findings

- **MAJOR-1.** v3 never checks that the current code reproduces the base run.
  - The base `match-decisions` file is not bound by any sealed hash (QueueRun.scala:282-293), and `codeVersion` is not compared.
  - A cluster-stage code change between the two runs, or a hand edit to the base `match-decisions`, is credited as cluster-caused. That breaks HQ-B's "fails closed for unrelated changes".
  - Fix: run `resolveClusters` on the base `match-decisions` with the base run ID and `arg.decided-at`. Require the result to equal the sealed base decisions and the base entity outputs. Add a refusal test.
- **MINOR-1.** The v3 trigger depends on whether `canonical-researchers` is present (Compatibility.scala:296-304). It should key on the manifest's declared outputs. `cluster-report.json`, which Phase 6 reads, is not compared to the recompute.
- **MINOR-2.** No test pins `attempt: 2` in the journal for the retry.
- **MINOR-3.** The fixed `threatsToValidity` text in code lacks A10/A11 and still says PROPOSED for the DBLP-suffix point.
- **Optional hardening.** The flag check is in `parseArgs` only. A programmatic `run(a)` skips it, though the cap still applies.

## Orchestrator disposition

MAJOR-1 is not waived. One narrow order, ER-G4, covers:
- MAJOR-1;
- MINOR-1, MINOR-2 and MINOR-3;
- the real-data harness run under v3, which also times the recompute on HP5.

After ER-G4: the check and a focused re-review of `recompute`.
