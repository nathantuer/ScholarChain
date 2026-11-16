# Work order R18: sliced code reviews of HP2

**Authorized by the human 2026-11-13** ("Fix, then sliced reviews"). **Read-only.** Three code-reviewer instances in parallel. **Budget: 60 minutes each, hard; report at 50 minutes** with a coverage table. Dispatched after the orchestrator's `sbt -batch check` for HP2 passed. No editing agent runs.

Rules: review only your slice's files (read others only to answer a specific question, and say so); report BLOCKER / MAJOR / MINOR / NIT with `file:line` and owner; do not repeat findings already recorded in `review-R16-sliced.md` or `review-R17-sliced.md` unless the code changed; verdict APPROVE / REQUEST-CHANGES / BLOCKED-ON for your slice; the `docs/agents.md` §7 contract.

Common context: `work-order-HP2-hadoop-engineer.md`, `HP2-report-and-verification.md`, `decision-package-D1.md` sections (c), (g) and "Teams…", CONTRACTS.md §5.3 (`MentionTeam`, `MentionAuthorship`, `MentionPairCandidate`), §5.10, §5.11, §6.1, §6.2, §7.1; README Phase 4 job 6.

Paths under `modules/hadoop/src/main/scala/scholarchain/hadoop/` (main) and `modules/hadoop/src/test/scala/scholarchain/hadoop/` (test).

| Slice | Files | Focus |
|---|---|---|
| U1 Work topics and mention attributes | main `source/SourceLinks.scala`, the HP2 changes in `source/OpenAlexNormalizer.scala`, `source/CrossrefNormalizer.scala`, `source/SourceRecords.scala`, `source/UnroutedIdentifiers.scala`, `jobs/SourceRekeyJob.scala`; test `HP2Suite.scala` (items 2 and 3) | field mapping vs §5.10/§5.11 and D1; validation; keys, sort, rekey; backstop read-rule changes do not hide identifiers; null handling; abstract and personal-data safety |
| U2 Teams for every source | main `jobs/MentionTeamsJob.scala`, `jobs/MentionPairsJob.scala`, the team wiring in `pipeline/HadoopPipeline.scala` and `pipeline/HadoopDriver.scala`, `common/Common.scala` (new counters); test `HP2Suite.scala` (item 4), `SourceJobPolicySuite.scala` (retention change) | per-source teams, authorships, pairs (n(n-1)/2, positions, provenance, year); oversize policy for all sources; DBLP byte-identity; new report and counters bounded; run-order change safe; job 5 year join |
| U3 R17 carry-overs and docs | test the HP2-item-0 tests in `OrcidJobSuite.scala`, `OrcidNormalizerSuite.scala`, `ExactIdentifierSuite.scala`, `DblpRecordScannerSuite.scala`; main `common/Identifiers.scala`, `orcid/OrcidNormalizer.scala` (comment changes), `dblp/DblpRecordScanner.scala` (ASCII check); `modules/hadoop/HADOOP.md` (the new HP2 section and the changed sections) | each R17 item fixed with a non-vacuous, revert-sensitive test; docs match code (run order, job numbering, reports, counters, validator agreement) |
