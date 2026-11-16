# Work order R4: code-reviewer, review of C2 (R3 corrections and README job 2)

**Read-only.** Owner: code-reviewer. **Budget: 45 minutes.** The test marker is current (orchestrator `sbt -batch check` exit 0, hash `d5d048e4…19d8aa` over 250 files). No editing agent runs.

Inputs: `work-order-C2-hadoop-engineer.md`, `C2-report-and-verification.md`, `review-R3-code-reviewer.md`, `CP-contract-gap-proposal-domain-engineer.md`, `modules/core/CONTRACTS.md` (§2, §2.1, §3.5, §5, §5.4, §5.6, §5.7, §6.1, §6.2), README Phase 4 job 2 and "Required operational behavior", `modules/hadoop/HADOOP.md`.

Review the new files under `modules/hadoop/src/main/scala/scholarchain/hadoop/source/`, `jobs/SourceNormalizeJob.scala`, `jobs/SourceRekeyJob.scala`, the changes to `HadoopPipeline.scala`, `HadoopDriver.scala`, `JobSupport.scala`, `Common.scala`, `DblpRecordScanner.scala`, `DblpExtractJob.scala`, and the new and changed tests. Check in particular:

1. Contract conformance:
   - every curated record validates under core's validators;
   - `workId` order and source record ID normal forms;
   - provenance (the source's own vs derived);
   - `abstractTextRef` format, and no abstract text anywhere (outputs, rejects, diagnostics);
   - `UnsupportedIdentifier` rules (no supported value diverted; correct reason and `coreNamespace`);
   - the entity provenance choice (the entity's own ID).
2. Silent loss: identifiers or records dropped without a counter, reject, diagnostic or `UnsupportedIdentifier`. The agent flags `referenced_works`, `related_works`, `observed_orcids`, `lineage` and `affiliations[].institution_ids`. Judge against CONTRACTS.md §2.1 and P4-3.
3. MapReduce correctness:
   - real jobs, with no mutable shared state across tasks;
   - deterministic keys and ordering;
   - partitioning, compression and idempotent run paths;
   - duplicate and conflict policies (`source-duplicate-key-v1`, rekey `RECORD_CONFLICT`);
   - counter balance.
4. R3 corrections: MINOR-1 to MINOR-3; NIT-1, the `JobSupport.path` change (any regression for DBLP inputs or `s3a://`/`hdfs://` roots); NIT-2.
5. Changes with wider effect: the run-manifest stage rename `hadoop-dblp` → `hadoop-ingest` (does any reader or contract name the stage?), the six added `reject-v1` codes, and job 1's new counter.
6. Tests: do they assert the behaviour claimed, including the malformed-fixture expectations in `datasets/schemas/phase4-fixtures.md`?

Output: verdict APPROVE / REQUEST-CHANGES / BLOCKED-ON; findings BLOCKER / MAJOR / MINOR / NIT with `file:line` evidence and owner; what you could not verify; the `docs/agents.md` §7 contract.
