# Work order R-P7-3: code-reviewer, focused review of S7-5 (EntityLinkLoader)

Read-only. Budget: 45 minutes. Return a verdict (APPROVE, REQUEST-CHANGES or BLOCKED-ON) with
findings ranked BLOCKER, MAJOR, MINOR, NIT, each with `file:line` evidence.

## Scope

Work order `work-order-S7-5-storage-engineer.md` (the requirements) and the agent's report
`agent-report-S7-5-storage-engineer.md` (claims to verify, not trust). Files:

- `modules/storage/src/main/scala/scholarchain/storage/load/EntityLinkLoader.scala` (new)
- `modules/storage/src/main/scala/scholarchain/storage/repo/EntityLinkCache.scala`
  (`evidenceIdsOmitted`)
- `modules/storage/src/main/scala/scholarchain/storage/parquet/ParquetRows.scala` (`graphNodes`,
  `graphEdges`)
- `modules/storage/src/main/scala/scholarchain/storage/cli/StorageLoadMain.scala`
  (`load-entity-links`)
- Tests: `load/EntityLinkLoaderSuite.scala`, `fixtures/EntityLinkFixtures.scala`,
  `parquet/ParquetSuites.scala`, `cli/StorageLoadMainSuite.scala`, `repo/RuntimeRepoSuites.scala`
- `modules/storage/STORAGE.md` §3.9, §4.2, §12, §15

## Questions to answer

1. **Human decisions honoured:** H7-1 Option A (Neptune validator, plan and loader unchanged;
   no author-mention or `RESOLVES_TO` reaches Neptune); H7-2 (nothing added for `DatasetSnapshot`,
   `DERIVED_FROM`, `SUPPORTED_BY`, `TextChunk`). Nothing outside `modules/storage/**`.
2. **Schema:** is the `EntityLink` change backward compatible (existing items' canonical JSON and
   content hash unchanged at `evidenceIdsOmitted = 0`)? Are keys (`pk`, `sk`) and attributes as in
   STORAGE.md §4.2, and does every access pattern stay a Query, never a scan?
3. **Ambiguity:** a shared name yields one item per researcher; statuses (including
   `SINGLETON_UNDECIDED`) preserved; the loader never picks one identity; ambiguity and
   result-bound counters correct.
4. **Provenance:** every item's evidence IDs come from the input edge, decision, authorship or
   node provenance and are tested to resolve; the evidence bound never drops IDs silently
   (counted on the item and in the report); bound arithmetic against the item size threshold.
5. **Idempotency:** same-run reload byte-identical; content conflict detected; another run's items
   coexist; the separate registry partition `DYNAMODB#<prefix>-entity-link-cache` is sound and
   does not collide with or weaken the metric-cache registry entries; `ACTIVE` untouched.
6. **Failure handling:** all-or-nothing validation before any write; every rejection in the work
   order item 4 implemented and tested; store errors map through `IssueCodes` to valid, written
   reports; mid-write failure leaves ledger and registry as the other loaders do; no name text or
   credentials in reports (hashed `name:` keys).
7. **CLI:** `load-entity-links` refuses without `--profile` and `--confirm-run`, like the other
   writing subcommands.
8. **Risk the agent raised:** do the new `IDENTITY_STATUS_MISMATCH` and `BLANK_ORCID` checks match
   Phase 6 output semantics (`modules/spark/SPARK.md`, core `GraphNode`/`GraphEdge`), or could they
   reject valid Phase 6 data? Is the rejected-record order (hash-map iteration) acceptable?

The orchestrator's `sbt -batch check` after S7-5: exit 0; projects 147 (1 ignored), 486, 451
(4 ignored), 257, 654, 44 passed, 0 failed (2,039);
`inputs-sha256=2bd4abfd4a4adcb410e8ac0d31f19539ff44ff54781953acca341032541d20a8` over 563 files.
