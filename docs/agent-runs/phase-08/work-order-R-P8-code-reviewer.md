# Work order R-P8: code-reviewer, Phase 8 implementation review

Budget: 60 minutes. Read-only. Review the Phase 8 working-tree changes against `ae046ce`
(`git diff` is not available to you; use the file list below and Read/Grep):

- core (D8-1): `modules/core/src/main/scala/scholarchain/core/model/{Enums,GraphEnums}.scala`,
  `ids/StableIds.scala`, `CONTRACTS.md` (§1, §3.5, §5.15, §11.13), `src/test/.../Phase8EnumExtensionSuite.scala`,
  `Phase6ContractSuite.scala`, `src/test/python/stable_id_vectors_p8.py`;
- build (B8-1): `build.sbt`, `project/Versions.scala`;
- storage (S8-1): `modules/storage/src/main/scala/scholarchain/storage/embedding/*`,
  `testkit/FakeEmbedder.scala`, `cli/EmbeddingCommands.scala`, the modified files listed in
  `docs/agent-runs/phase-08/agent-report.md` (S8-1 row and the S8-1 report: VectorMetadata,
  IndexSchemas, VectorLoader, NeptuneLoader, EntityLinkLoader, EntityLinkCache, RunLedger, Retrier,
  AwsErrors, S3VectorsStore, StorageLoadMain) and their suites; STORAGE.md §16 (incl. §16.0 as
  built), §12, §14, §15;
- rag (R8-1): everything under `modules/rag/src/**`, `modules/rag/RAG.md` (§12 as built),
  `prompts/schemas/semantic-context-v1.json`.

Against: README :1434-1482 (Phase 8 gate G1-G6), :1386-1431, :1688-1689, :3099;
`docs/agent-runs/phase-08/prompt.md` §4.1 (storage behaviours 1-20), §4.2 (rag 1-18), §4.3, §4.4,
§6; `decision-register.md` (H8-1..H8-5, Q1-Q3, O1-O10); the approved designs (`review-R-D8-2.md`).

Focus:

1. **Correctness** of the runner (skip/conflict/stale-model order, retries, dead letters, resume,
   RunLedger steps and counters, document-before-vector ordering, idempotency), planner
   (validation reasons, duplicates, slot rules, bounds), retrieval (filters, topK, model check,
   `fetchText` hash and chunk-parent verification), chunker (code points, substring, `ch1:`).
2. **Grounding**: templates emit only facts present in their inputs; evidence IDs complete; no
   LLM text; institution and community rules (O7); Phase 6 summaries pass through byte-identical.
3. **Gate G5 and safety**: no metric value returned as authoritative; untrusted excerpts; no
   prompt-injection path into metadata or control flow.
4. **Providers**: Titan request/response and error classification match
   `bedrock-titan-verification.md`; no network in tests; offline embedder refused on live paths;
   secrets only by env-var name; nothing logs a key.
5. **Phase 7 preservation**: the eight NIT fixes are correct; T7-used symbols unchanged; Phase 7
   behaviours unchanged except as documented.
6. **Stable IDs** (D8-1): additive only; frozen vectors untouched.
7. **Tests**: meaningful assertions (not non-null checks), every failure path the docs claim has a
   test; list claimed-but-untested behaviours.
8. **Known open items** (do not re-report as defects unless wrong in substance): live CLI wiring
   not built (`LIVE_WIRING_NOT_BUILT`), live `RequiresAws` suites not written, S3 exact fallback and
   SQS adapter not built, `StorageSettings` cost/binding parsing not built, smoke check (e)
   weakened under the lexical embedder, dry run needs `-J-Xmx6g` (assess the cause: is the manifest
   reader holding all unit lines with document text in memory, and is that a scalability defect for
   a larger corpus?).

Verdict APPROVE / REQUEST-CHANGES / BLOCKED-ON with BLOCKER, MAJOR, MINOR, NIT findings, file:line
evidence and the expected fix and owner. Return the review as your report.
