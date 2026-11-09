# Work order B: hadoop-engineer (Phase 4, package B: jobs 1 and 6)

**Owner:** hadoop-engineer. **Scope:** `modules/hadoop/**` only. No other agent is running.

Read: `CLAUDE.md`, `docs/agents.md`, `.claude/agents/hadoop-engineer.md`, README "Phase 4" (lines 1107-1198; the authoritative requirements), `docs/agent-runs/phase-04/prompt.md`, `decision-register.md`, `A1-report-and-verification.md` (local-runner facts) and `A2-report-and-verification.md`, `modules/core/CONTRACTS.md` (the pre-resolution records, `TextNormalization`, `CuratedLayout`, `JsonLinesFiles`, `HadoopConfig`, `AbstractRefs`), `datasets/schemas/dblp.md`, and `datasets/schemas/phase4-fixtures.md` with the fixtures it describes.

## Hard requirements

- **Real MapReduce** (P4-7; gate README :1191): every job uses `org.apache.hadoop.mapreduce` (InputFormat, Mapper, Partitioner, Reducer, counters), runs through `Job.waitForCompletion` with `mapreduce.framework.name=local`, and goes through the framework's shuffle and sort. No in-memory shortcut counts. In tests, set `mapreduce.jobtracker.staging.root.dir`, `hadoop.tmp.dir` and `mapreduce.cluster.local.dir` to a temporary directory.
- **Contracts:** emit only `core` records, through `core` codecs (`Json.canonicalLine`), paths (`CuratedLayout`) and normalization (`TextNormalization`). If `core` lacks something you need, stop and return BLOCKED-ON domain-engineer; do not define cross-stage formats in `hadoop`. The reject-record format is yours (ownership table): versioned (for example `reject-v1`), JSON Lines, carrying the source, the input URI and locator, a reason code, a bounded excerpt (never abstract text), the run ID and the snapshot.
- **Operational** (README :1161-1168): counters for input, accepted, rejected, duplicate, conflict, oversize author team, emitted pair, missing key and schema failure (oversize block belongs to package D, but define the counter group now); an explicit, documented partition strategy (`HadoopConfig` reduce tasks); idempotent output paths containing the run ID and snapshot; no mutable shared state; compressed intermediate output (map-output compression with a codec proven in A1) and gzip final output; deterministic output for deterministic input.
- **Provenance** on every output record (source, snapshot, run ID, source record IDs).

## Job 1: DBLP record extraction (README :1124-1128)

- A custom InputFormat and RecordReader that reads **complete DBLP records without splitting a record across mappers**: a record belongs to the split in which its start tag begins, and the reader reads past the split end to finish it. Compressed (`.gz`) input is not splittable. Support every record type present in the fixtures and samples.
- Decode DBLP's DTD entities without network access (mirror the approach of `datasets/scripts/parsers.py`, and document it).
- Extract the key, title, ordered authors, year, venue fields, `ee` links, URLs and record type. Emit **valid** `WorkRecord` and `AuthorMention` records that pass `core` validation; route invalid ones to rejects.
- Detect duplicate keys in the reducer, with a counter and a deterministic choice documented. Malformed or unsupported records go to rejects.

## Job 6: publication teams, authorship and pairs (README :1149-1155)

- From job 1's output, through a real shuffle keyed by work: one `MentionTeam` per retained work (ordered mentions), `MentionAuthorship` per mention, and `MentionPairCandidate` for every unordered pair, exactly n(n−1)/2 per work before consolidation, with work ID, year, positions, team size and provenance.
- **P4-9:** never drop pairs. The oversize-team threshold from `HadoopConfig` only **flags and counts**: report the work IDs, team sizes and pair counts. Keep the pair order deterministic.
- Meet the envelope's rule that lines are sorted by record key within each part. If that needs a second MapReduce stage (for example a shuffle by `pairId` that also performs `MentionPairs.consolidate`), add it; it counts as a real job too.

## Points from the package A review (`review-A-code-reviewer.md`, `A4-report-and-verification.md`)

- **Duplicate keys:** the fixtures include `DupExact24`, two identical records, and `DupConflict24`, two records with the same key but different content (2 versus 3 authors). They collide on sw1 and am1. Define, document and test a deterministic policy. For example: identical duplicates are merged with a duplicate counter, and conflicting duplicates are all rejected with a conflict counter. Never pick a winner by input order. `MentionPairs.consolidate` reports a conflict for differing duplicates.
- **Entities:** the repository has no `dblp.dtd`. Use an embedded entity table, mirroring `datasets/scripts/parsers.py`. Never fetch the DTD.
- **Logging:** if A5 has added the test-only SLF4J binding (check `build.sbt`), you may create `modules/hadoop/src/test/resources/simplelogger.properties`.
- **Abstract references:** if you emit any, use dotted source field paths with no `.` or `..` segments.

## Driver, tests and run

- A driver (`Tool`) that runs job 1 and then job 6 from a `HadoopConfig` plus an injected run ID, and writes the run manifest per CONTRACTS.
- **Unit tests:** the parser, entity decoding, record boundaries, key functions, and pair generation for teams of **1, 2, 3 and larger** (hand-checkable expected pairs).
- **Local-runner integration tests:**
  - (a) split-boundary correctness with a small `mapreduce.input.fileinputformat.split.maxsize`, so records straddle splits; assert every record is read exactly once;
  - (b) counters equal the expected counts in `phase4-fixtures.md`;
  - (c) rejects are written and counted;
  - (d) the giant team (at least 1,000 authors) produces exactly n(n−1)/2 pairs and is flagged as oversize;
  - (e) **determinism:** two runs (different run IDs) give logically identical output after normalizing run-specific fields, and the same input with the same run ID gives byte-identical files;
  - (f) every output record validates against `core`, and carries provenance.
- Run the bounded local pipeline (jobs 1 and 6) over the committed DBLP samples plus the Phase 4 synthetic fixtures. Report: the job graph, the mapper and reducer key-value contracts, partition counts, every counter, reject counts and reasons, output paths, the largest observed team, and the largest pair expansion.
- Make clear which results come from synthetic fixtures and which from the real samples.
- If you need test-time logs, a test-only SLF4J binding is available as a build-engineer request (BLOCKED-ON build-engineer); do not edit the build yourself.

## Verification

`sbt -batch hadoop/scalafmtAll`, then `sbt -batch check`. Report the exit code, per-suite counts and the `markTestRun` line. Do not stage, commit or push. If anything blocks you, report BLOCKED-ON with the exact message; do not wait indefinitely. Report with the `docs/agents.md` §7 contract.
