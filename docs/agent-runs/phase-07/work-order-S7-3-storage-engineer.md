# Work order S7-3: storage-engineer, Neptune

Budget: 90 minutes. Write `modules/storage/**` only. Follow
`docs/agent-runs/phase-07/storage-common-rules.md` and `modules/storage/STORAGE.md` (§3, §7, §9;
reviews `review-R-D7*.md`). Prerequisites: S7-1, B7, S7-2. No AWS calls, no Git writes.

1. **`NeptuneCsvValidator` (§3.7):** headers equal core `NeptuneCsv`; every edge endpoint exists in
   the vertex files with the right label; canonical pair order; every `COAUTHORED_WITH` edge has
   supporting works (or `supportingWorksRef` inside the `S3` manifest), each supporting work is a
   `Work` vertex with `AUTHORED` edges from both researchers, and the work count fits
   `jointPublicationCount`; duplicate `~id`; BOM; row counts and hashes against the manifest; every
   row carries the run ID. Every rejection reason has a test.
2. **`NeptuneLoadPlan` and `NeptuneLoader` (§3.1-§3.2):** one request per manifest file, vertices
   before edges, `s3a://` → `s3://` through `S3Uri.render`, `SOURCE_PREFIX_NOT_UNIQUE`, the occupant
   claim and per-submission re-check (`OCCUPANT_LOST`), recording invocations before the first
   request (R-D7-2 MINOR-1), ambiguous `StartLoaderJob` reconciliation, status polling with every
   documented status classified, the per-label element-count success check, `RunLedger` steps,
   load report.
3. **`CypherQueries` (§3.6):** constant texts with literal limits, parameters encoded as a
   JSON string with core `Json.canonicalLine`, validated inputs, result decoders; the `FakeGraph`
   evaluates the same query shapes for tests (as §3.6 and §9 say).
4. **Adapters:** `NeptuneDataBulkLoader` and `NeptuneDataQuery` on `NeptunedataClient` (SigV4,
   retries off), with request-construction tests against SDK model objects; the IAM read-only role
   design stays in STORAGE.md §3.8 (Terraform is infra-engineer's).
5. **Gate tests:** an ID-equality test (gate 2: `~id` passed through byte for byte from a
   Spark-shaped CSV fixture); an evidence-trace test (gate 3: each `COAUTHORED_WITH` edge resolves
   to supporting `Work` vertices and both `AUTHORED` edges, and a broken trace is rejected);
   idempotent reload of the same run on `FakeGraph`; a different run refused.
6. `RequiresAws` suite `NeptuneIT` as §9 describes (written, not run).

Do not load AuthorMention or `RESOLVES_TO` (human decision H7-1 is open). Do not create
`DERIVED_FROM`, `SUPPORTED_BY`, `DatasetSnapshot` or `TextChunk` data (§3.10 gaps).

Validation: the common rules' sbt commands. Report with the `docs/agents.md` §7 contract.
