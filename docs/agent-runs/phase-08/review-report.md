# Phase 8 review report (all reviews by code-reviewer, read-only; archived verbatim-summary files)

| Review | Scope | Verdict | Findings | Repairs |
|---|---|---|---|---|
| R-D8 (`review-R-D8.md`) | designs: STORAGE.md §16, RAG.md | REQUEST-CHANGES | 0 B, 8 M, 11 m, 6 n | S8-0R, R8-0R; rulings O9 |
| R-D8-2 (`review-R-D8-2.md`) | repaired designs | **APPROVE** | 0 B, 0 M, 6 m, 9 n | minors carried into S8-1/R8-1 (O10) |
| R-P8 (`review-R-P8.md`) | implementation: D8-1, B8-1, S8-1, R8-1 | REQUEST-CHANGES | 0 B, **2 M**, 6 m, 10 n | repair-01 (storage), repair-02 (rag, incl. live wiring) |
| R-P8-2 (`review-R-P8-2.md`) | repairs, T8, I8-1 | **APPROVE** | 0 B, 0 M, 6 m, 8 n | repair-03 (infra), repair-04 (storage), repair-05 (rag) |

## MAJOR findings and their resolution

- R-D8 M1-M8 (chunk contract, filters, corpus fields, cost reporting, RunLedger contract,
  community size, T7 compatibility, D8-1 sequencing): resolved in the designs (R-D8-2) and, for M8,
  by sequencing (B8-1 → D8-1 → S8-1).
- R-P8 MAJOR-1 (fatal embed errors did not fail fast; cause lost): resolved by `EmbedErrorClass`
  and provider classification (repair-01, repair-02; verified R-P8-2).
- R-P8 MAJOR-2 (manifest held whole in memory): resolved for the live ingest path (header-only
  reads, lazy verified parts, parent once, streamed history); the reviewer judged the remaining dry-run
  memory use an acceptable documented local limit that does not block H8-1 (R-P8-2).

| R-P8-3 (`review-R-P8-3.md`) | repair-03, 04, 05, 06 | **APPROVE** | 0 B, 0 M, 0 m, 5 n | — |
| R-C8 (`review-R-C8.md`) | closing: B8-2 (H8-6), I8-2/I8-3 (H8-7), S8-7 | **APPROVE** | 0 B, 0 M, 3 m, 2 n | deferred to before the AWS window (efficiency, human instruction) |

## Open after R-P8-3 (none blocks local acceptance)

- N-MINOR-4 (Phase 7 loader grants on production indexes): **decided H8-7, removed** (I8-2,
  reviewed R-C8).
- R-C8 MINOR-1..3, NIT-1..2 (opt-in run path: zero-test success, alias assertion, parse tests;
  runbook wording): before the AWS window (build-engineer, infra-engineer).
- NITs to clear before the AWS window (owners): N-NIT-5 (test-engineer); NIT-A (infra-engineer);
  NIT-B, NIT-E (storage-engineer); NIT-C, NIT-D (rag-engineer).
- Documented limits: `SLOT_KEY_CHANGED` across shards checks only the newest manifest; no
  two-ingest-run test; planner heap at 100,000 units unmeasured; credential detection verified only
  with synthetic exceptions.

The repair-04/05 tree failed one orchestrator check (T8 1b, 6c: ledger vs result `s3PutRequests`);
repair-06 fixed it, and R-P8-3 reviewed the fix. The independent T8 invariant caught a defect that
the owners' own suites did not.
