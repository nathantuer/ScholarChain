# Work order R17: sliced re-reviews of HX2 and DS5 (changed lines only)

**Authorized by the human 2026-11-13** ("Fix, then sliced reviews"). **Read-only.** Four code-reviewer instances in parallel. **Budget: 60 minutes each, hard; report at 50 minutes** with a coverage table. Dispatched after the orchestrator's `sbt -batch check` for DS5 passed. No editing agent runs.

Rules: check only that each listed R16 finding is fixed as claimed and that the fix is correct and tested (a revert would fail a test); look for new defects only in the lines the fix touched; do not re-review unchanged code; do not repeat findings already recorded unless the code changed. Verdict APPROVE / REQUEST-CHANGES / BLOCKED-ON for your slice; findings with `file:line` and owner; coverage table; the `docs/agents.md` §7 contract.

Inputs: `review-R16-sliced.md` (findings and routing notes), `HX2-report-and-verification.md`, `DS5-report-and-verification.md`, `work-order-HX2-DS5-fixes.md`.

Paths are under `modules/hadoop/src/main/scala/scholarchain/hadoop/` (main) and `modules/hadoop/src/test/scala/scholarchain/hadoop/` (test) unless written in full.

| Slice | R16 findings to verify | Files |
|---|---|---|
| T1 Job 3 and occurrences | S3-MAJOR-1, S3-MINOR-1/2, S3-NIT-1..4, S4-7 | main `jobs/ExactIdentifiersJob.scala`, `source/SourceOccurrences.scala`; test `ExactIdentifierSuite.scala` (the R16 tests), `SourceOccurrenceSuite.scala` |
| T2 ORCID job and normalizer | S1-1..7, S1-3b routing | main `orcid/OrcidNormalizer.scala`, `jobs/OrcidNormalizeJob.scala`; test `OrcidJobSuite.scala` |
| T3 DBLP, counters and non-canonical | S2-MINOR-1..3, S2-NIT-1..4, S4-1..5, S6-NIT-4 | main `dblp/DblpRecordParser.scala`, `dblp/DblpRecordScanner.scala`, `common/Identifiers.scala`, the counter lists in `jobs/DblpExtractJob.scala` and `jobs/SourceNormalizeJob.scala`; test `DblpRecordParserSuite.scala`, `DblpRecordScannerSuite.scala` (R16 tests), `SourceC5Suite.scala`, `SourceR5Suite.scala`, the S4-2 test in `ExactIdentifierSuite.scala` |
| T4 Wiring, docs and the validator | S5-MINOR-1..4, S5-NIT-1..5; S6-MINOR-1/2, S6-NIT-1..3, S4-6 | main `pipeline/HadoopPipeline.scala`, `common/Common.scala`; `modules/hadoop/HADOOP.md` (changed sections); test the S5 tests in `ExactIdentifierSuite.scala`, `SourceJobPolicySuite.scala`; `datasets/scripts/parsers.py` (ORCID section), `datasets/scripts/validate_manifest.py`, `datasets/tests/test_normalization.py` (DS5 tests), `datasets/tests/test_manifest.py` (`SidecarRecordIdsEndToEndTest`), `datasets/schemas/{orcid,crossref,dblp,openalex}.md` |
