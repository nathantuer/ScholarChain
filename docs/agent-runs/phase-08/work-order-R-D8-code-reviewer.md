# Work order R-D8: code-reviewer, Phase 8 design review

Budget: 40 minutes. Read-only. Review the two Phase 8 designs **together**:

- `modules/storage/STORAGE.md` §16 (lines about 1992-2355) and the §5 and §15 pointers (S8-0);
- `modules/rag/RAG.md` (R8-0).

Against:

- README.md :1434-1482 (Phase 8 work order and gate), :2295-2326, :1386-1431, :1500-1535 (Phase 9
  consumers), :1688, :3099;
- `docs/agent-runs/phase-08/prompt.md` §2-§6 (the human's authorization: H8-1 to H8-5, professor
  Q&A items, required storage behaviours 1-20, rag behaviours 1-18, §4.3 index documentation,
  §4.4 retrieval interface, §6 test list);
- `docs/agent-runs/phase-08/decision-register.md` (rulings O1-O8; O7 resolves RAG.md §11),
  `phase8-common-rules.md` (module boundary), `bedrock-titan-verification.md` (provider facts);
- core contracts (`modules/core/CONTRACTS.md` §3.5 `ss1:`/`ch1:`, §5.15) and the existing storage
  code that §16 says it keeps or adapts (`load/VectorLoader.scala`, `vectors/*`, `repo/RunLedger.scala`,
  `repo/ArtifactRegistry.scala`, `ports/VectorStore.scala`).

Check in particular:

1. **Interface agreement** between §16 and RAG.md (embedding port and version string, corpus unit,
   provenance run, document types, chunk keys, index subjects, retrieval port vs
   `SemanticContextRetriever`). List every mismatch.
2. **Gate items** G1-G6: is each met by the design (key ↔ text conflict, model version stored and
   checked, S3 pointer with hash verification, smoke tests, metrics never from vectors, cost and
   object counts)?
3. **Grounding**: no template field without a data source; no LLM text; no invented institution,
   topic or abstract content; evidence IDs preserved.
4. **Idempotency, resume, retries, dead letters, RunLedger counters**: correct and testable on
   fakes; no unbounded loops; skip-unchanged keyed on text hash and model (not provenance).
5. **S3 Vectors limits** (STORAGE.md §5.1): filterable budget, non-filterable key count (at most
   10), immutable settings, `topK`, 500 per `PutVectors`.
6. **Stable IDs**: existing IDs unchanged; the `INSTITUTION` and `DocumentType` additions (D8-1)
   are additive; `ch1:` inputs deterministic.
7. **Scope discipline**: nothing that needs AWS or a paid call runs in tests; Neptune graph model
   not expanded; SQS not claimed; Phase 7 behaviour and tests preserved (T7 under `tests/**`).
8. **Feasibility** for a one-day implementation: flag anything over-engineered that could be cut
   without losing a requirement.

Verdict: APPROVE, REQUEST-CHANGES or BLOCKED-ON, findings ranked BLOCKER / MAJOR / MINOR / NIT,
each with file:line evidence and the fix you expect. Return the review as your report (the
orchestrator archives it as `review-R-D8.md`).
