# Decision request H7-1: AuthorMention vertices and `RESOLVES_TO` edges in Neptune

> **DECIDED (human, 2026-11-23): Option A**, a scoped deferral, not permanent removal; README
> compliance risk recorded; Option C to be reconsidered before the first full-scale Neptune load in
> Phase 14. The §3.10 gaps are deferred (TextChunk revisited in Phase 8). `EntityLinkLoader` built
> as a Phase 7 follow-up (S7-5). Verbatim decision in `decision-register.md` (H7-1, H7-2, H7-3).
> The text below is the original request, unchanged.

Phase 6 left this to Phase 7 (Phase 6 decision register, round 2,
"Neptune scope"). The Phase 7 work order asks for options, tradeoffs and a recommendation, with no
silent scope expansion (`prompt.md` §5). Full analysis: `modules/storage/STORAGE.md` §3.9.

## Facts (Phase 6 run e301)

- The README graph model (:640-663) lists `AuthorMention` and `RESOLVES_TO`. Phase 6 writes both as
  Parquet (`nodes/type=author-mention`, `edges/type=resolves-to`, 6,178 rows each) and leaves them
  out of the Neptune CSV.
- e301 Neptune load size without them: 3,550 vertices and 25,750 edges (29,300 elements).
- Researcher identity status: 1,730 clustered, 264 singleton, 111 singleton-undecided (of 2,105).
- `am1:` mention IDs are stable across runs. A `RESOLVES_TO` edge ID includes the
  entity-resolution decision, so it changes whenever entity resolution is rerun.
- Any inclusion needs a Neptune CSV for both types: either spark-engineer extends the Phase 6
  export, or storage renders CSV from Parquet using new header constants in core
  (domain-engineer). Neither exists today.

## Options

| Option | Added to Neptune | Tradeoff |
|---|---|---|
| **A. Exclude (status quo)** | 0 | Graph stays researcher-level. Mention-level provenance questions are answered from S3 Parquet or the `EntityLinkCache` table. No new export or contract. |
| **B. Include all** | 12,356 elements (about +42 %) | Full README model in one store. Larger graph, growing faster than researchers at full scale; a new entity-resolution run always needs a fresh graph. Needs a new export (Spark or core headers). |
| **C. Only uncertain identities** (mentions of the 111 singleton-undecided researchers) | about 222 elements (about +0.8 %; estimated, not measured) | Shows uncertain links explicitly in answers. Needs a documented filter rule plus the new export. |
| **D. C plus duplicated-slot cases** | between C and B (not measured) | More rules; size unknown. |

## Recommendation (storage-engineer, reviewed in R-D7 and R-D7-2)

**A for Phase 7**, with C as a later step if runtime evaluation shows answers need uncertain links
in the graph. It needs no new export or core contract, keeps the bounded AWS test small (budget
B-25), and the mentions stay traceable through S3.

## What the implementation does today

Option A. The Neptune validator rejects any author-mention or `RESOLVES_TO` file
(`UNKNOWN_FILE_SET`), and the T7 suite confirms that the only Spark IDs missing from the graph are
exactly the author-mention nodes and resolves-to edges. `EntityLinkLoader` is not implemented, and
its design depends on this decision (STORAGE.md §15.2).

## Related gaps, also for the human (STORAGE.md §3.10)

`DatasetSnapshot` vertices, `DERIVED_FROM`, `SUPPORTED_BY` and `TextChunk` are in the README graph
model but are not produced by Phase 6. Each needs a contract amendment (domain-engineer). A new
derivation rule or stable ID also needs your sign-off. `TextChunk` belongs to Phase 8. None is loaded
or invented in Phase 7.

**Decision needed:** A, B, C or D, and whether the §3.10 gaps are deferred.
