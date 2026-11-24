# Review R-P8-2 (code-reviewer, read-only): re-review after repairs, T8 and I8-1

Archived by the orchestrator from the reviewer's report (2026-11-23). Commands: none. Relied on the
orchestrator check (exit 0, 2,241 passed, 0 failed, 8 ignored, `c5ea0f8f…dc6e`).

**Verdict: APPROVE. 0 BLOCKER, 0 MAJOR, 6 MINOR, 8 NIT.**

## R-P8 findings

All RESOLVED: MAJOR-1 (EmbedErrorClass; fatal → FAIL_FAST, batch released, code kept; store
Authorization/MissingResource/Quota also fatal; rag classification; tests), MINOR-1..6, NIT-1..10.
MAJOR-2 RESOLVED for the live ingest path (header-only reads, lazy verified parts, parent once,
streamed `earlierSlots`, residency test, `LocalPipeline` summary only), PARTIAL overall. **Judgment:
the remaining memory use does not block H8-1 on the live path** (runner holds one part plus one
batch; build-corpus bounded by `maxUnitsPerRun`; the builder supports shards and bindings accept
several ingest runs, so scaling is a procedure change, not architectural); the dry run's
in-memory fakes and 95.8 MB parts are an acceptable documented local limit.

Live wiring: refusals intact (profile, confirm-run, offline-test, config, STORE_ROOT_MISMATCH,
PROVIDER_MISMATCH, run IDs); no secrets in config or logs; named profile and Region, SDK retries
off; no AWS in tests (only `LiveSuites` builds real clients); live suites tagged and bounded. T8
assertions meaningful (G1, G2, G3, G5, idempotency, resume, injection). I8-1: index settings equal
`IndexSchemas`; IAM no `*`, no create/delete, Bedrock limited to the Titan ARN; labels distinguish
verified and assumed prices; stop conditions and teardown present; plan counts unverified (no plan).

## New MINOR

1. **N-MINOR-1** credential-provider failures: Bedrock `SdkClientException` → IO_ERROR (transient,
   `Providers.scala:90`); store non-I/O `SdkClientException` → Validation (`AwsErrors.scala:111-116`)
   → batch dead-lettered (`EmbeddingIngestRunner.scala:575-577, :341-345`). Should be fatal/
   authorization in both. (rag, storage)
2. **N-MINOR-2** scaling procedure: `--shard` not exposed (RAG.md:453); `unitsPerPart` not
   configurable (`LiveWiring.scala:59-60`); no two-ingest-runs-one-index test; `earlierSlots` checks
   only the newest manifest (`EmbeddingPlanner.scala:279-282`); planner heap at 100,000 unmeasured.
   Document. (rag, storage)
3. **N-MINOR-3** README §11.4 runbook stale (`LIVE_WIRING_NOT_BUILT`; missing `--config`,
   `--ingest-run`, `--attempt-run`; README.md:1002-1006, :1056-1062). (infra)
4. **N-MINOR-4** Phase 7 loader role gains `PutVectors`/`GetVectors` on the production indexes
   (`iam.tf:109-112`); broader than least privilege; **human decision** before apply. (infra, human)
5. **N-MINOR-5** build-corpus rejections (Titan guard, CorpusBuilder) only printed as counts
   (`RagCorpusMain.scala:138, :166-168`); persist with record IDs. (rag)
6. **N-MINOR-6** store-side fatal path weakly tested (`EmbeddingIngestRunnerSuite.scala:403-408`).
   (storage)

## New NIT

1 `maxResidentParts` always 1 (`ManifestReading.scala:176`); 2 configured API timeout ignored
(`Providers.scala:105`, `LiveWiring.scala:268`); 3 `ingest` does not check the manifest is under the
store root (`RagCorpusMain.scala:184-199`); 4 `CorpusCliSuite.scala:21` default AWS factory; 5 weak
injection assertion (`T8SemanticIntegrationSuite.scala:589`); 6 `s3PutRequests` counts only created
objects (`EmbeddingIngestRunner.scala:627-630, :1005-1008`); 7 `r.toOption.get` drops the error code
(`LiveSuites.scala:129`); 8 `production_index_distance_metric` accepts `euclidean`
(`variables.tf:71-80`).

Residual risks: nothing live (H8-5); a part load briefly holds bytes, string and lines (several
hundred MB at 5,000 e301-sized units per part); with shards, `SLOT_KEY_CHANGED` covers only the newest
manifest.
