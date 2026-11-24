# Work order repair-02: rag-engineer, R-P8 rag findings and live wiring (built, never run)

Budget: 120 minutes. Write `modules/rag/**`, `prompts/**` only. Follow `phase8-common-rules.md`.
No AWS call, no Bedrock or Voyage call, no network, no Git writes. Report with the §7 contract.
Read `review-R-P8.md` and storage-engineer's repair-01 report (pasted below by the orchestrator)
first; storage's API changed in repair-01.

## A. Review findings

1. **MAJOR-1 (rag side):** map provider errors to storage's new error class: authorization
   (401/403, `AccessDeniedException`), missing model or resource (`ResourceNotFoundException`, 404),
   quota exhausted (`ServiceQuotaExceededException`), missing key (`API_KEY_MISSING`) → fatal;
   throttling/5xx/timeouts → transient; validation (400, input too long) → invalid. Tests for each.
2. **MAJOR-2 (rag side):** `LocalPipeline` does not retain `PlanResult.units` or other whole-corpus
   copies beyond what the dry run needs; after repair-01, rerun the e301 dry run **with the default
   heap** first (and only if it fails, with `-J-Xmx2g`, reporting which), and report the counts and
   whether they equal the previous run (7,403).
3. **MINOR-3:** a coauthor without `jointPublicationCount` is skipped and counted (never printed as
   0); test.
4. **MINOR-4 (rag side):** `SemanticContextRetriever` records query-embedding latency and storage
   query latency per query and exposes them (for the live latency samples, README :1472).
5. **MINOR-5:** the Voyage seam catches `NonFatal` and returns a fixed message without exception
   text.
6. **MINOR-6 (rag tests):** retrieval test (l) asserts the drop code; `SemanticContextSuite`
   validates value types against `prompts/schemas/semantic-context-v1.json` (including `null` for
   absent options).
7. **NIT-1..5, 9:** dead code; delete the dry-run temporary directory (a bounded, non-recursive or
   API-based delete of the directory the dry run created, never a shell `rm -rf`); count
   `paperSourceOmitted` after acceptance; deterministic bridge grouping; `graphRunIds` from kept hits
   and `documentType` from the verified document; a plan-time Titan token guard (character-based
   bound documented as conservative).

## B. Live wiring (H8-5: build and test offline; never run)

8. `build-corpus` with an `s3://` store root and `ingest` use the real adapters: storage's
   `AwsClients` (S3, DynamoDB, S3 Vectors) with the named `--profile` and `--region`, and a
   `BedrockRuntimeClient` (SDK retries off) for Titan, or the Voyage client by configuration. All
   existing refusals stay (`--profile`, `--confirm-run` = graph run, offline embedder refused). Add a
   `--config <file>` with a placeholder-only `rag-ingest.example.conf` (bucket, table names, index
   names, Region, descriptor, unit prices marked ASSUMPTION or VERIFIED, `maxUnitsPerRun`). Tests:
   the wiring builds the right objects from config without contacting AWS (construction only, or a
   factory seam with fakes); `LIVE_WIRING_NOT_BUILT` is gone.
9. Live suites tagged `RequiresAws` (excluded from `sbt check`; **not run**): `TitanLiveIT` (one
   short text: dimension 1,024, norm ≈ 1, token count reported), `RetrievalLiveIT` (against an
   ingested index: the named smoke queries, latency samples p50/p95 over a bounded number of
   queries, S3 pointer fetch with hash check), `VoyageLiveIT` (one text, only if a key variable is
   set). Each reads its target from environment variables named in the suite and never prints a
   secret. Bound every loop.
10. RAG.md §12 updated (what is wired, how to run it after approval, the exact commands).

## Validation

Short sbt commands: `rag/testOnly` on touched suites (at most 3 runs per group), then
`rag/scalafmt; rag/Test/scalafmt`, then one `rag/test` run; the dry run once (see item 2).
