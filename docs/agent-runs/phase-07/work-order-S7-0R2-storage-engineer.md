# Work order S7-0R2: storage-engineer, design fixes from review R-D7

Budget: 35 minutes. Write `modules/storage/STORAGE.md` only (Markdown; no sbt). Follow
`docs/agent-runs/phase-07/storage-common-rules.md`. No AWS calls, no Git writes.

Read `docs/agent-runs/phase-07/review-R-D7.md` in full, including the orchestrator rulings O9.
Fix every finding as follows:

1. **M1:** redesign ArtifactRegistry occupancy: an explicit occupant per store and per index (for
   example `pk` = store, `sk` = `OCCUPANT#GRAPH` or `OCCUPANT#<indexName>`), claimed with a
   conditional write (`attribute_not_exists(sk) OR graphRunId = :run`) **before the first load
   request**, never released by a loader (only a human reset of the store releases it). Define the
   state machine including the same-run retry transitions (FAILED→LOADING, LOADED→LOADING) and how
   concurrent loaders are serialized. Update §3.1, §4.5, §5.5 and every reference.
2. **M2:** RunLedger step keys use a unique file identity (manifest index or a hash of the path);
   SHA-256 becomes an attribute. Add a test case (two header-only parts with equal bytes) to §9.
3. **M3:** tag the `totalRecords` meaning `[U]` (cite the status-response note in V2: records count
   individual values, not lines; a 4-column row counts as 3), add it to §14, make a mismatch a
   reported warning, and add a bounded openCypher element count per label as the success check.
   NeptuneIT records the observed values.
4. **m1:** correct the H7-1 option B size (about +42 %: 12,356 added over 29,300 loaded) and check
   every other number in §3.9.
5. **m2:** add a venue field to `paper-abstract-v1` and a dominant-topic field to
   `collaboration-community-v1`, or record each as a gap with the reason (what Phase 6 provides).
6. **m3:** tag the exception-carried old item `[U]`, add to §14, and add the fallback: a strongly
   consistent `GetItem` when the exception carries no item.
7. **m4:** reconcile an ambiguous `StartLoaderJob` (for example `ListLoaderJobs` plus status
   checks of recent loads with the same source) before any resubmission; describe it in §3.1 and §7.
8. **m5 (ruling O9):** parquet-hadoop and the Hadoop client jars are `Optional` scope in `storage`,
   isolated in one package used only by the loader CLI; update §1 and §8.
9. **m6 (ruling O9):** add `createIndex` and `describeIndex` to the `VectorStore` port; Terraform
   (infra-engineer) creates the bucket and indexes; before any load the loader compares
   `describeIndex` with `IndexSpec` and refuses on a difference (`INDEX_SPEC_MISMATCH`). Update §1,
   §5 and §9.
10. **m7, m10:** use `[U]` where the verification file does not state the fact; list the openCypher
    features of Q1-Q5 in §14.
11. **m8 (ruling O9):** no TTL on anything a claim cites; QuerySession items that hold plans,
    answers and claims have no TTL; TTL only on genuinely transient state, if defined. Note the
    service-engineer confirmation as an open item.
12. **m9:** a total order for Q3's tie-break.
13. **n1-n6:** as the review says.

Keep every line at 100 characters or fewer; no trailing whitespace. Return the report contract
(`docs/agents.md` §7) with one line per finding saying how it was fixed.
