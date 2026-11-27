# Phase 11 repair record (orchestrator)

Every first-round finding (`reviews/R-P11-1A.md` .. `R-P11-1D.md`), its owner, disposition and rerun
evidence. "Rerun" refers to the T11-2 tests run (`agent-reports/T11-2.md`, 1,286 passed) and the
orchestrator integration check (progress ledger, EXIT=0, 4,161 passed, inputs-sha256 24f72587…df79).

| Finding | Severity | Owner | Disposition | Repair | Rerun evidence |
|---|---|---|---|---|---|
| R-P11-1C MAJOR-1 (REJECTED pair merged transitively) | MAJOR | entity-resolution-engineer | Repaired under human decision G11-1 (cannot-link, both paths; Q5 closed) | ER11-1 (er-cluster-v2) | P11ClusterRejectedPairSuite 4/4; G11PolicySuite; SharedIdMergeSuite |
| R-P11-1C MINOR-1 (weak LLM ACCEPT applied) | MINOR | entity-resolution-engineer | Repaired under G11-2 (abstain) | ER11-1 (er-adjudication-map-v2) | P11LlmWeakAcceptCharacterizationSuite 9/9 (inverted) |
| R-P11-1C MINOR-2 (publisher MD5 optional) | MINOR | dataset-engineer | Repaired | DS11-1 | datasets PublisherMd5MandatoryTest (9), 387 OK |
| R-P11-1C NIT-1 (entities in CDATA) | NIT | hadoop-engineer | Carried, nonblocking (DBLP has no CDATA; cosmetic) | — | — |
| R-P11-1C NIT-2 (guessed key duplicate) | NIT | hadoop-engineer | Carried, nonblocking (documented policy) | — | — |
| R-P11-1D MINOR-1 (title/name injection into answerText) | MINOR | rag-engineer | Repaired | R11-1 (DisplayText) | P11RenderedTextInjectionSuite 3/3; P11DisplayTextScreeningSuite 15/15 |
| R-P11-1D MINOR-2 (one evidence ID, two contents) | MINOR | rag-engineer | Repaired | R11-1 (CoauthorEdgeListingRead, `edge-listing` URN) | P11EvidenceIdContentSuite 2/2; P11ListingEdgeEvidenceSuite 3/3 |
| R-P11-1D MINOR-3 (keys-env fallback) | MINOR | service-engineer | Repaired | SV11-1 | P11ServiceKeysEnvSuite 3/3; P11KeysEnvFailClosedSuite 4/4 |
| R-P11-1D MINOR-4 (test passes on its regression) | MINOR | test-engineer | Repaired | T11-1 | T10EntrySuites, T10PersistenceTraceSuite |
| R-P11-1D NIT-1, NIT-2 (vacuous test risks) | NIT | test-engineer | Repaired | T11-1 | T10RefusalNoEchoSuite 3/3; T10ApiBenchmarkSuite 38/38 |
| R-P11-1D NIT-3 (token counts 0) | NIT | rag-engineer | Repaired | R11-1 | AbsentTokenCountSuite 5/5 |
| R-P11-1D NIT-4 (chunk drop silent) | NIT | rag-engineer | Repaired | R11-1 | ChunkDropSuite 3/3 |
| R-P11-1D NIT-5 (summary dedup silent) | NIT | rag-engineer | Repaired | R11-1 | Phase6SummaryRepeatSuite 3/3 |
| R-P11-1D NIT-6 (config double error, http.host) | NIT | service-engineer | Repaired | SV11-1 | Phase11RepairSuite 12/12 |
| R-P11-1B MINOR-1 (tolerant Idempotency-Key oracle) | MINOR | test-engineer | Repaired | T11-1 | T10ApiRequiredSuite R6; P11IdempotencyKeyWireSuite 6/6 |
| R-P11-1B MINOR-2 (Phase 10 reports condensed, AG-15) | MINOR | human (docs/agent-runs) | Open for the human: dated retrospective note option; archived Phase 10 files not rewritten | — | — |
| R-P11-1B NIT-1 (retry docs) | NIT | service-engineer | Repaired | SV11-1 | SERVICES.md §4 |
| R-P11-1B NIT-2 (repeated headers) | NIT | service-engineer | Repaired | SV11-1 (DUPLICATE_HEADER) | P11DuplicateHeaderSuite 5/5; T10ApiSecuritySuite S6 |
| R-P11-1B NIT-3 (lenient sameShape) | NIT | service-engineer | Repaired | SV11-1 | OpenApiContractSuite 11/11 |
| R-P11-1A F1 / AG-05 (raw bidi in fixtures) | MINOR | test-engineer | Repaired | T11-1 | P11SourceHygieneSuite 5/5 |
| R-P11-1A F2 (CONTRACTS.md status text) | MINOR | domain-engineer | Repaired | D11-1 | core 598 |
| R-P11-1A F3 (unbounded benchmark-file read) | MINOR | spark-engineer | Repaired | SP11-1 (8 MiB cap) | GraphRunSuite (5 new) |
| R-P11-1A F4 / AG-06 (no S3 Vectors self-test case) | MINOR | factory-engineer + human | **Not repaired**: `.claude/hooks/**` is out of bounds in Phase 11 (no hook/guard/safety-control modification). Structural coverage verified by reading. Human decision at the gate | — | — |
| R-P11-1A F5 (other invisible characters) | NIT | path owners | Repaired in tests/**, core (NormalizationSuite), datasets; carried for entity-resolution (CompareNormalizationSuite:77, AdjudicationSuite:283), storage (FakeGraphSuite:156) and remaining core non-zero-width spaces | T11-1, D11-1, DS11-1 | P11SourceHygieneSuite; scans |
| R-P11-1A F6 (max-hops unbounded) | NIT | spark-engineer | Repaired | SP11-1 (≤ 50) | GraphRunSuite |
| R-P11-1A F7 (backlog file ownership) | NIT | human | Open for the human: authorship/location of `docs/autograder-repair-backlog.md` | — | — |
| G11-7 (COAUTHORS_DISJOINT not a standalone abstain reason) | — | entity-resolution-engineer | Repaired under human decision G11-7 (amends G11-2) | ER11-2 (8-code weak set; label v2 kept) | G11PolicySuite (35); P11CoauthorsDisjointG117Suite 7/7; check EXIT=0 4,177 passed; R-P11-3 APPROVE |
| R-P11-2 P-1 (CONFLICT not a cannot-link in union-find) | policy | human | Retained by G11-8; documented limitation | — | — |
| R-P11-1A F7 (backlog authorship) | NIT | human | Closed by G11-6 (documentation-engineer at the orchestrator's direction; kept in place, unstaged) | — | — |
| R-P11-1B MINOR-2 (Phase 10 report format) | MINOR | human | Closed by G11-5 (dated retrospective note; archives unchanged) | — | — |
| ER11-1 follow-up (Spark pinned er-cluster-v1) | — | spark-engineer | Repaired | SP11-1 | GraphRunSuite (v1 refused) |

## Autograder backlog dispositions (AG identifiers)

| AG | Phase 11 result |
|---|---|
| AG-01 | Unchanged; human evidence reconciliation (later) |
| AG-02 | CLAIMS_NOT_DONE unresolved (human); RAG claims verified false positive; Phase 10 report-format gap confirmed (R-P11-1B MINOR-2) |
| AG-03 | Verified false positive (test literal; tfvars evidence holds no credentials), pending human confirmation |
| AG-04 | Verified false positive (justified constants), pending human confirmation |
| AG-05 | Confirmed defect, repaired (T11-1) |
| AG-06 | Structural guard coverage verified by reading; self-test case missing (F4), not repaired (safety-control files out of bounds) |
| AG-07 | Every Spark collect classified: no whole-graph collect; one unbounded driver read found and repaired (F3) |
| AG-08, AG-09, AG-10, AG-11, AG-12, AG-14 | Later-phase requirements; not claimed done anywhere |
| AG-13 | O02 verified false positive |
| AG-15 | Applied in Phase 11 (verbatim archives); Phase 10 gap recorded |
