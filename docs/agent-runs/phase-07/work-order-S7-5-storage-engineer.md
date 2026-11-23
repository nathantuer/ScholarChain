# Work order S7-5: storage-engineer, EntityLinkLoader (Phase 7 follow-up, human decision H7-3)

Budget: 90 minutes wall clock. Write `modules/storage/**` only. Follow
`docs/agent-runs/phase-07/storage-common-rules.md`. No AWS calls of any kind, no Terraform, no Git
writes, no paid API calls. Report with the `docs/agents.md` §7 contract. If something you need lies
outside `modules/storage/**` (for example a core contract change), stop and return BLOCKED-ON with
the owner; do not work around it.

## Decisions that bind this order (`decision-register.md`)

- **H7-1 Option A:** AuthorMention vertices and `RESOLVES_TO` edges stay in the Phase 6 Parquet
  exports and are **not** loaded into Neptune. Do not change the Neptune validator, plan or loader.
- **H7-2:** `DatasetSnapshot`, `DERIVED_FROM`, `SUPPORTED_BY`, `TextChunk` are deferred. Do not add
  them.
- **H7-3:** build `EntityLinkLoader` now, with tests for idempotency, ambiguous researcher
  identities, source references, and failure handling.

## Context to read first

- `modules/storage/STORAGE.md` §3.9, §4.2 (EntityLinkCache design), §7 and §7.1 (errors), §15.2
  (the "`EntityLinkLoader` is not implemented" bullet, which this order replaces).
- Existing code: `repo/EntityLinkCache.scala` (the repository and `EntityLink` record, S7-2),
  `load/MetricCacheLoader.scala` (the closest loader pattern: manifest verification, Parquet
  download and hash check, all-or-nothing validation before write, run ledger, report, issue codes),
  `load/IssueCodes.scala`, `load/ReportRecords.scala`, `parquet/ParquetRows.scala`,
  `cli/StorageLoadMain.scala`.
- `modules/spark/SPARK.md` around lines 200-275, 355-365 and 1457-1530 (author-mention nodes,
  `RESOLVES_TO` edges, researcher nodes, and the `S3` load manifest that lists their Parquet files).
- Core records (read only): `GraphNode`, `GraphEdge`, `IdentityStatus`, `TextNormalization`,
  `StableIds`, `LoadManifest`.

## Required behaviour

1. **Sources.** Phase 6 graph-run outputs only: researcher nodes, author-mention nodes and
   `RESOLVES_TO` edges as listed in the run's `S3` load manifest, verified (hash, size, row count)
   before use like the other loaders. Curated-zone Hadoop `AuthorMention` records (for `dblp-pid:`
   and `openalex:` keys) are **out of scope**: if those keys cannot be derived from Phase 6 outputs,
   do not emit them, and document the gap in STORAGE.md §4.2 and §15.2. Every row must belong to the
   manifest's graph run (`GRAPH_RUN_MISMATCH` otherwise).
2. **Links produced** (`EntityLink`, existing repository):
   - `mention:<am1:…>` → the researcher its `RESOLVES_TO` edge points to; `evidenceIds` include that
     `ge1:` edge and the `md1:`/`au1:` evidence the edge carries.
   - `name:<TextNormalization.name(raw)>` for each mention's raw name and each researcher's display
     name → researcher(s).
   - `orcid:<ORCID>` from researcher nodes when present.
   - `identityStatus` and `displayName` from the researcher node.
   Several mentions that yield the same (lookup key, researcher) must collapse into one item, with
   the union of evidence IDs in a deterministic order. Define and document a bound on evidence IDs
   per item that keeps the item under the configured size threshold, and test it; never silently
   drop provenance without a counted, reported outcome.
3. **Ambiguity is preserved, never resolved by the loader.** A name shared by several researchers
   yields one item per researcher under the same `pk`. Researchers with `SINGLETON_UNDECIDED` (or
   any non-clustered status) keep that status in the item. Report counts of ambiguous keys (keys
   with more than one researcher) and keys over the configured lookup result bound, so the runtime
   knows `RESULT_BOUND_EXCEEDED` can occur.
4. **Referential integrity, all-or-nothing before any write:** a mention without exactly one
   `RESOLVES_TO` edge, a `RESOLVES_TO` edge whose mention or researcher is not in the run, an edge
   of the wrong type, a blank normalized name, a key over the DynamoDB key limit (`KEY_TOO_LONG`),
   an invalid stable ID, or differing content for the same key in the same run, rejects the load
   with `VALIDATION_FAILED` and rejected-record entries before the first write (as `MetricCacheLoader`
   and `VectorLoader` do).
5. **Idempotency:** `putIdempotent`; a same-run reload leaves the table byte-identical
   (created = N, then unchanged = N); a stored item with other content for the same key is
   `CONTENT_CONFLICT`. Items of another graph run coexist (the run is in `sk`); decide whether
   the loader needs a registry occupant claim, following the §4 design and the metric-cache
   precedent, and document the choice.
6. **Failure handling:** store errors (including real-looking AWS codes through `IssueCodes`),
   missing files, hash, size or row-count mismatches, undecodable rows, and a failure part way
   through writing must each produce a valid, written load report with the right issue code, and the
   run ledger state as the other loaders leave it. No record text or credentials in report details.
7. **CLI:** a `load-entity-links` subcommand in `StorageLoadMain` that, like the other writing
   subcommands, refuses without `--profile` and `--confirm-run`. It must not be run (no AWS).
8. **Docs:** update STORAGE.md §4.2, §12 gate mapping if affected, and §15 (status; remove the "not
   implemented" bullet; list what is tested only on fakes).

## Tests (on the in-memory fakes; module-local under `modules/storage/src/test/**`)

At least: idempotent reload (created then unchanged, byte-identical fake table); ambiguous name
across two or more researchers (one item each, statuses preserved, including `SINGLETON_UNDECIDED`);
collapse of repeated (key, researcher) pairs with merged, ordered evidence; evidence bound
behaviour; source references (every item's evidence IDs resolve to the input edge, decision or
authorship IDs; `lookup` returns them); each validation rejection in item 4 with no write performed;
each failure in item 6 with a valid written report; content conflict on a pre-seeded item; graph-run
mismatch; CLI refusals without `--profile` / `--confirm-run`. A Parquet round-trip test for the new
row types if the reader needs new decoders.

## Validation

The common rules' sbt commands (`storage/test`, then `sbt -batch check`); report exact counts. Keep
Markdown and dot-before-glob patterns out of Bash command text (use Write or Edit for Markdown). A
guard block is reported, never retried in another form.
