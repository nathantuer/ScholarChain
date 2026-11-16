# Work order R15: code-reviewer, review of HP1 (README job 3 and the ORCID normalizer)

**Read-only.** Two code-reviewer instances in parallel. **Budget: 90 minutes each, hard; report at 80 minutes** with a coverage table. Dispatched after the orchestrator's `sbt -batch check` for HP1 passed (marker `f669a4f4…4c0c7`). No editing agent runs.

Common inputs: `work-order-HP1-hadoop-engineer.md`, `HP1-report-and-verification.md`, `decision-package-D1.md`, `decision-register.md` ("D1 decisions"), CONTRACTS.md §2, §5.6, §5.8, §5.9, §6.1, §6.2, §7.1, `modules/hadoop/HADOOP.md` (the new sections), the "Identifier read rules" sections of `datasets/schemas/{dblp,crossref,openalex,orcid}.md`.

## R15-a: ORCID normalizer and non-canonical counting

Scope: `orcid/OrcidNormalizer.scala`, `jobs/OrcidNormalizeJob.scala`, `common/Identifiers.scala`, the generalized `dblp/DblpRecordScanner.scala`, `DblpXmlInputFormat.scala`, `DblpRecordParser.scala` changes (no DBLP regression), non-canonical counting in `DblpExtractJob.scala`, `SourceNormalizeJob.scala`, `OpenAlexNormalizer.scala`, `CrossrefNormalizer.scala`; tests `OrcidNormalizerSuite`, `SourceNormalizerSuite`, `SourceC5Suite`, `SourceR5Suite`.
Check: `PersonRecord` mapping matches §5.9 and D1 (names and employers only; personal-data note; no other free text); split safety of the generalized scanner; every malformed case rejected once with the right reason; new reject codes documented; non-work claimed IDs never become occurrences; relationship handling; the non-canonical rule equals the dataset validator's (carriers, whitespace) and the cross-check test is meaningful; reject excerpts cannot leak names beyond what existing reject policy allows; DBLP behaviour unchanged.

## R15-b: job 3 and wiring

Scope: `jobs/ExactIdentifiersJob.scala`, `source/SourceOccurrences.scala`, occurrence emission in `DblpExtractJob.scala`, `SourceNormalizeJob.scala`, `OrcidNormalizeJob.scala`, `source/SourceRecords.scala`, `pipeline/HadoopPipeline.scala`, `HadoopDriver.scala`, `jobs/JobSupport.scala`, `common/Common.scala`; tests `ExactIdentifierSuite`, `SharedRuns`, `RunLayoutSuite`, `SourceJobPolicySuite`, `SourcePipelineSuite`, `LocalSampleRun`.
Check: every relation emitted correctly and validated; **the job 3 input choice** (working occurrence lines instead of curated outputs): are occurrences written only for retained copies, do they agree with the curated records in every case (duplicates, conflicts, rejects, rekey), and is anything identifier-bearing in the curated output missing from occurrences or vice versa; partition contiguity by `RecordKeys.exactIdentifierPartition` for any reducer count; K1 (no conflict record); counters bounded and reconciling; reports bounded; reducer memory; determinism; retention and manifest; test runtime (455 s, thin margin).

Output (each): verdict APPROVE / REQUEST-CHANGES / BLOCKED-ON for its scope; findings BLOCKER / MAJOR / MINOR / NIT with `file:line` and owner; coverage table; the `docs/agents.md` §7 contract.
