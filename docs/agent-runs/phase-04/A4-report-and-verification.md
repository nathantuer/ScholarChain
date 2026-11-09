# Package A4: domain-engineer report (condensed) and orchestrator verification

## Report (as returned): STATUS COMPLETE

**Repairs** (each with tests):
- **m1:** `titlePrefix` returns `Left` when no word remains after folding. Tests cover titles made only of combining marks, format characters, punctuation, or short words.
- **m2:** new `AbstractRefs.dotSegmentError` rejects `.` and `..` segments, including percent-encoded forms, and also `%2F` and `%5C`. It is checked on render, parse and every run input URI; 12 traversal variants are tested.
- **n3:** the field is written `abstract_inverted_index` in both places (dotted field names, no leading `/`). A leading `/` is now rejected.
- **n4:** normalization and blocking run under the `tr-TR` and `az-AZ` default locales. The test checks the locale was active and compares results with a ROOT baseline, restoring the locale in `finally`.
- **n5:** `MatchCandidate` feature names are rejected if any word is score, decision, threshold, confidence, probability or match, or the name ends in one of them. This deliberately over-rejects `yearMismatch` and `underscore`, which is documented and tested.

**P4-3:** new additive record `UnsupportedIdentifier`, written to `curated/unsupported-identifiers/…`.
- It has no stable ID and is never a block key, match key or feature. The raw value is kept exactly.
- Fields: `rawNamespace`, `rawValue`, `fieldPath`, and a reason (`UNSUPPORTED_NAMESPACE` or `INVALID_FOR_NAMESPACE`).
- Validation stops supported IDs being misreported as unsupported.
- No Semantic Scholar recognition: such values are `UNSUPPORTED_NAMESPACE`. The deferral is documented.
- New G2 items in CONTRACTS §10.2: **P4-j** (`UnsupportedIdentifier` and the decision-word rule) and **P4-k** (the Semantic Scholar deferral).

**Additivity:**
- 46 of 47 baseline fixture and config files are byte-identical.
- `field-sets.json` is +11 (+60/−0 against HEAD).
- No stable-ID formula was added or changed.

**Guard blocks:**
1. A `python3` heredoc editing CONTRACTS.md was blocked by the marker check (an over-block). The agent made the same edits with the Edit tool. That is the documented file-tool route (compare the B6 workaround), not a scripted retry.
2. `sbt check | grep …; echo` was blocked. The agent then ran plain `sbt -batch check`, as the block message itself directs.

**Downstream notes for hadoop:**
- Jobs 2 and 3 write and count `UnsupportedIdentifier` records.
- Job 5 feature names must pass the decision-word rule.
- Abstract references use dotted field paths.

## Orchestrator verification (§8.2)

`sbt -batch check > scratchpad/check-A4.log 2>&1; echo "sbt exit=$?"` gave **`sbt exit=0`**:
- manifest validation OK;
- core `Passed: Total 312`; tests `Passed: Total 16`;
- `datasetPythonTests: OK: Ran 275 Python tests (exit 0)`;
- `markTestRun: wrote .claude/.last-test-run (inputs-sha256=bdf21ed7ebbad1408ab7f1142e72519243d5e8980a756ca7ccd2c26d5d4fdb00 over 206 relevant files)`. This equals the agent's value.

**Accepted.** Independent review of A4 is pending; it runs together with the next build micro-task's review.
