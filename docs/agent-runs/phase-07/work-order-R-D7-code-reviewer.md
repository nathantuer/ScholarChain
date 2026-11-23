# Work order R-D7: code-reviewer, Phase 7 storage design review

Budget: 30 minutes. Read-only. Review `modules/storage/STORAGE.md` (design only; no code exists yet)
before implementation starts.

Sources: README.md :1350-1433 (Phase 7 work order and gate), :640-668 (graph model), :2295-2349
(S3 Vectors, OpenSearch); `docs/agent-runs/phase-07/decision-register.md`;
`docs/agent-runs/phase-07/aws-docs-verification.md` (verified AWS facts, decision O8);
`modules/spark/SPARK.md` §8k-§8l; `modules/core` (`model/Records.scala`, `model/GraphRecords.scala`,
`model/GraphContracts.scala`, `ids/StableIds.scala`, `layout/*`, `CONTRACTS.md`); `CLAUDE.md` module
boundaries.

Check:

1. **Coverage:** every item of README :1362-1421 and every gate item :1424-1431 has a design.
2. **Correctness against the verified facts:** each `[V<n>]` claim matches
   `aws-docs-verification.md`; nothing marked `[V<n>]` goes beyond what that file states; every
   still-unverified fact is `[U]` and is not relied on without a fallback.
3. **Contract fidelity:** no invented researcher, work, edge or summary IDs; keys and IDs reuse
   core stable IDs; Phase 6 layouts unchanged; `s3a://` handling correct.
4. **Idempotency and failure handling:** S3 put-if-absent, DynamoDB conditional writes
   (`putIdempotent`), Neptune reload rules (one graph run per graph), S3 Vectors duplicate keys and
   the cross-run refusal; the retry table (retry only transient errors; never retry validation or
   condition failures; ambiguous 500s).
5. **DynamoDB keys support every stated access pattern** without scans or unjustified indexes; TTL
   only where disposable; item-size handling.
6. **Vector metadata:** no long text; fits the CLASSIC limits; filter fields per README :2303-2324.
7. **Module boundaries and dependencies:** storage depends only on core; the dependency proposal
   (AWS SDK 2.46.8, parquet-hadoop 1.16.0, Hadoop client 3.4.2) and its effect on `rag`, `services`
   and `tests`.
8. **Scope:** no Phase 8 work (embedding generation, index population); H7-1 and the `DERIVED_FROM`
   / `SUPPORTED_BY` / `DatasetSnapshot` / `TextChunk` gaps are presented as human decisions, not
   decided; OpenSearch excluded with reasons; integration tests bounded, `RequiresAws`-tagged, and
   not run.
9. **Cost plan:** consistent with B-25; Neptune last and separately approved; estimates labelled.

Return a verdict (APPROVE, REQUEST-CHANGES or BLOCKED-ON) with findings ranked BLOCKER, MAJOR,
MINOR, NIT, each with `file:line` evidence and the owner who should fix it.
