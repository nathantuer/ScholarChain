# Review R-D7 (code-reviewer, 2026-11-23): REQUEST-CHANGES (0 BLOCKER, 3 MAJOR, 10 MINOR, 6 NIT)

Design review of `modules/storage/STORAGE.md` after S7-0R. The reviewer used only Read, Grep and
Glob. Findings verbatim in substance (lightly condensed by the orchestrator); every finding is
owned by storage-engineer unless noted.

**Passed:** no IDs invented; Phase 6 layouts unchanged; `s3a://` translation correct (§2.5); no
long text in vector metadata and the CLASSIC limits fit; storage depends only on core; no Phase 8
work; H7-1 and the `DERIVED_FROM` / `SUPPORTED_BY` / `DatasetSnapshot` / `TextChunk` gaps left to
the human; OpenSearch excluded with reasons; integration tests tagged, bounded and not run; cost
plan consistent with B-25.

| # | Severity | Finding |
|---|---|---|
| M1 | MAJOR | ArtifactRegistry does not enforce "one graph run per graph" or the per-index S3 Vectors refusal: (a) the key (`pk` = store, `sk` = `ACTIVE` / `RUN#…`, :728-729) has no index part; (b) `ACTIVE` is set only after `LOADED` (:739-740), so a failed run B's persisted data (failed loads are not rolled back, [V1]) can be overlaid by run C, and two concurrent loaders are not serialized; (c) no FAILED→LOADING or LOADED→LOADING transition for the same-run reload. Fix: an explicit per-store, per-index occupant claimed conditionally before the first load, released only by a human reset; define retry transitions. |
| M2 | MAJOR | RunLedger step key `STEP#<target>#<file sha256>` (:633) collides for identical files: header-only empty parts (SPARK.md:1466-1467) share a SHA-256, so the second step write fails its condition. Fix: key by a unique file identity (manifest index or path hash); keep SHA-256 as an attribute. |
| M3 | MAJOR | The Neptune success check "`totalRecords` equals manifest `records`" (:295-297) relies on an unverified meaning; V2 lists the field only (and its status-response page counts "individual records, not lines": a 4-column row counts as 3). Fix: tag `[U]`, add to §14, record the observed value in NeptuneIT; until then a mismatch is a warning, or compare element counts with a bounded openCypher count. |
| m1 | MINOR | H7-1 option B size wrong (:542): 12,356 added elements over 29,300 loaded is about +42 %, not +25 %. Input to a human decision; correct it. |
| m2 | MINOR | Missing filter fields from README :2303-2307: community "dominant topic" (:868) and paper "venue" (:859-873); add them or record gaps. |
| m3 | MINOR | `putIdempotent` reads the old item from `ConditionalCheckFailedException` (:605-611); V7 confirms only the parameter. Tag `[U]`, add to §14, fall back to a strongly consistent GetItem. |
| m4 | MINOR | An ambiguous `StartLoaderJob` failure with `mode = NEW` can start an untracked second load; reconcile (for example `ListLoaderJobs`, which the role has) before resubmitting. |
| m5 | MINOR | Hadoop client jars in `storage` Compile scope reach `rag` and `services` (assembly, build.sbt:296-316). Decide the approach (owner: storage-engineer; build-engineer implements). |
| m6 | MINOR | README :1392 "Create and query vector-bucket and index abstractions": no create abstraction; who creates indexes, Terraform support and the check against `IndexSpec` are not stated (storage-engineer; infra-engineer for Terraform). |
| m7 | MINOR | §7 tags `LOAD_S3_READ_ERROR` "transient" `[V2]` (:1024-1025); V2 lists it but does not say transient. Use `[U]`. |
| m8 | MINOR | QuerySession TTL (30 days on `AnswerResponse` and `QueryPlan`, :686-700) while EvidenceBundles stay forever: claims would vanish; CLAUDE.md rule 6 requires runtime claims to resolve to stored records. Justify or keep (service-engineer to confirm). |
| m9 | MINOR | Q3 `ORDER BY hops ASC LIMIT 1` (:439-440) has no tie-break; add a total order. |
| m10 | MINOR | openCypher features used in Q1-Q5 (variable-length relationship variables, `all(...)`, list comprehensions over `nodes(p)` and `relationships(p)`, `IN $list`) are not verified (V5); tag `[U]` and list in §14. |
| n1 | NIT | :479 "five non-core file sets": there are six. |
| n2 | NIT | :876 `textHash` = `sha256:<hex>` attributed to core `IdEncoding.textHash`, which returns bare hex; say storage adds the prefix. |
| n3 | NIT | Retry wording inconsistent (:159 vs :1021). |
| n4 | NIT | :1095-1096: `commonSettings` already applies `awsIsolationEnv` to `storage` (build.sbt:150-155, 291). |
| n5 | NIT | §11 Neptune client: possible extra network charges (public IPv4, NAT, SSM endpoints) not listed as `[U]`. |
| n6 | NIT | Query access patterns do not mention paging (`LastEvaluatedKey`) (:648-649, :700). |

Reviewer risks: `[V<n>]` claims were checked only against `aws-docs-verification.md` (itself a
substitute for the aws-docs tool, O8); the `[P6]` e301 figures were not checked (private path);
Maven transitive claims unverified until build-engineer resolves them.

## Orchestrator rulings (O9)

- **M1-M3, m1-m4, m7, m9, m10, n1-n6:** fix as the reviewer proposes (work order S7-0R2).
- **m5 (Hadoop jars):** no new sbt module (that would amend the CLAUDE.md module table). Put
  parquet-hadoop and the Hadoop client jars in `storage` as **`Optional`** scope, so they are not
  passed to `rag`, `services` or their assemblies; the loader CLI runs from `storage`'s own
  classpath or assembly. The parquet reader is isolated in one package and loaded only by the
  loader CLI. build-engineer verifies that this compiles and that `services` does not get the jars.
- **m6 (index creation):** the bucket and the five indexes are created by Terraform
  (infra-engineer; README :3249-3250 links the `s3vectors_vector_bucket` and `s3vectors_index`
  resources), applied by the human. The `VectorStore` port also gets `createIndex` and
  `describeIndex` (README :1392). The fake implements both; the AWS adapter implements both but
  only `describeIndex` is used outside tests, to check a live index against `IndexSpec`
  (dimension, metric, non-filterable keys) before any load (`INDEX_SPEC_MISMATCH`).
- **m8 (QuerySession TTL):** no TTL on anything a claim cites. `QueryPlan`, `AnswerResponse` and
  their claims are kept as long as their evidence bundles. TTL is allowed only on genuinely
  transient session state, if any is defined; otherwise QuerySession has no TTL. Recorded as an
  open item for service-engineer (Phase 10).
- Re-review: R-D7-2 after S7-0R2.
