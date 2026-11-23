# Agent report S7-1 (storage-engineer), verbatim

```text
S7-1 is done. All 161 storage tests pass (0 failed), downstream `rag` and `services` still compile, and `STORAGE.md` carries the R-D7-2 amendments. The full `sbt -batch check` (§8.2) has not been run; that is yours.

STATUS: COMPLETE (the full check, which is the definition of done, has not been run here, as the work order says)
OWNER: storage-engineer
WORK ORDER: S7-1. Under `modules/storage/**` only, with no new dependencies: `uri`, `config`, `retry`, `ports`, `testkit` fakes, port contract suites, `StorageLayout`, and `LoadReport`/`RejectedRecord` codecs, with tests. Plus the R-D7-2 amendments to `STORAGE.md` (MINOR-1, MINOR-2, NIT-1 to NIT-3).

FILES CREATED (all under modules/storage/):
- Main code, in `src/main/scala/scholarchain/storage/`: `uri/S3Uri.scala`; `config/StorageSettings.scala`; `retry/Retry.scala`; `ports/` (`StoreError.scala`, `ObjectStore.scala`, `KeyValueTable.scala`, `Graph.scala`, `VectorStore.scala`, `package.scala` with the `Item` type alias); `vectors/VectorTypes.scala`; `testkit/` (`FailureInjector.scala`, `FakeObjectStore.scala`, `FakeKeyValueTable.scala`, `FakeGraph.scala`, `FakeVectorStore.scala`); `layout/StorageLayout.scala`; `load/ReportRecords.scala`
- Example config: `src/main/resources/scholarchain/storage/storage.example.conf` (placeholders only)
- Tests, in `src/test/scala/scholarchain/storage/`: `contract/` (`PortContractSuite.scala`, `ObjectStoreContractSuite.scala`, `KeyValueTableContractSuite.scala`, `GraphContractSuite.scala`, `VectorStoreContractSuite.scala`); `testkit/` (`FakeObjectStoreSuite.scala`, `FakeKeyValueTableSuite.scala`, `FakeGraphSuite.scala`, `FakeVectorStoreSuite.scala`); `uri/S3UriSuite.scala`, `retry/RetryPolicySuite.scala`, `config/StorageSettingsSuite.scala`, `layout/StorageLayoutSuite.scala`, `load/ReportCodecSuites.scala`, `ports/PortTypesSuite.scala`

FILES MODIFIED:
- `modules/storage/STORAGE.md`: status line, §1 (config key namespace and example path), §2.4 (`putIfAbsent` now takes `runId`; NIT-1); §3.1 steps 2-3 and the "Recorded" paragraph (MINOR-1 and MINOR-2), reconciliation "No match" now waits for a second listing (NIT-2); §4.5 (`RUN#.loadRunIds` appended before the first request, `RUN#` gets a `version` field, new "Holder re-check" paragraph, MINOR-2); §5.5 vector-side MINOR-1 and MINOR-2; §9 crash-after-submit and `OCCUPANT_LOST` tests in `NeptuneLoaderSuite` and `VectorLoaderSuite`, TTL test kept with its reason (NIT-3), list of the S7-1 suites; §14 item 22 (NIT-2). Every line still at most 100 characters.
- Deleted: `modules/storage/src/main/scala/.gitkeep` and `modules/storage/src/test/scala/.gitkeep`.

COMMANDS RUN (before each sbt run, `ps` showed 0 sbt processes; `timeout` is not installed on this Mac, so sbt ran without it):
1. `sbt -batch "storage/compile"`: exit 0, no warnings.
2. `sbt -batch "storage/compile"`: exit 1, one exhaustivity error in `FakeGraph.scala:151`, which I fixed.
3. `sbt -batch "storage/compile"`: exit 0.
4. `sbt -batch "storage/test" > <scratchpad>/s7-1-test.log 2>&1`: test run 1, sbt exit=0.
5. `sbt -batch "storage/scalafmt; storage/Test/scalafmt"`: exit 0, two `[success]` lines.
6. `sbt -batch "storage/test" > <scratchpad>/s7-1-test2.log 2>&1`: test run 2, sbt exit=0.
7. `sbt -batch "rag/compile; services/compile"`: exit 0, two `[success]` lines.
8. Read-only `git status`, `find` and `awk` (line-length checks).

TEST RESULTS (test run 2, after formatting): `[info] Passed: Total 161, Failed 0, Errors 0, Passed 161`. Run 1 gave the same totals. Per suite, all 0 failed and 0 ignored: S3UriSuite 13; RetryPolicySuite 12; StorageSettingsSuite 14; StorageLayoutSuite 9; LoadReportCodecSuite 5; RejectedRecordCodecSuite 4; PortTypesSuite 6; FakeObjectStoreContractSuite 6; FakeObjectStoreSuite 7; FakeKeyValueTableContractSuite 7; FakeKeyValueTableNoOldItemContractSuite 7; FakeKeyValueTableSuite 20; FakeGraphContractSuite 5; FakeGraphSuite 23; FakeVectorStoreContractSuite 6; FakeVectorStoreSuite 17.

No test is tagged `RequiresAws`, and none touches AWS, the network or `~/.aws`. Waits use an injected sleeper and clock, so no test sleeps.

VALIDATION RESULTS: every path written is under `modules/storage/`; no new dependency (`build.sbt` untouched; only core, upickle/ujson and typesafe-config through core); no port uses an SDK type; every `UriRejection` reason (10 codes) triggered; every `ErrorClass` and `RetryStop` exercised; every settings limit checked at both ends; every `LoadReport` and `RejectedRecord` validation message triggered; codecs checked against literal canonical JSON; all listed fake behaviours tested (put-if-absent 412 and 409, condition failure with and without the old item, ambiguous 500, `BatchWriteItem` with `UnprocessedItems` and duplicate keys, throttling, `Query` paging, item and key size limits, TTL items readable until removed, `~id` upsert, edge-endpoint and multiple-edge checks, vector metadata limits, index spec immutability); downstream compile passes (a weak signal: `rag` and `services` contain only `.gitkeep`); no AWS calls, no Git writes, no guard blocks; within the 75-minute budget.

ASSUMPTIONS: config keys under `scholarchain.store.*` (environment `SCHOLARCHAIN_STORE_*`), separate from core's `scholarchain.storage.*`; `profile` required; core's `ConfigLoader` internals are `private[config]`, so `StorageSettingsLoader` reproduces their conventions; `IndexSpec` and vector types in `scholarchain.storage.vectors`; `LoadReport` and `RejectedRecord` in `scholarchain.storage.load`; contract suites in test sources with an overridable `contractTags` for `RequiresAws` subclasses; `LoadReport` fields schemaVersion, layoutVersion, loadRunId, graphRunId, target, manifestUri, manifestSha256, outcome, startedAt, endedAt, counters, rejectedRecords, issues, parameters, provenanceIds; absent `RejectedRecord.index` written as JSON null; fake assumptions for `[U]` behaviours stated in scaladoc (ItemSize estimate; 1 MB pages; duplicate vector keys in one request reject the request; metadata size as canonical JSON bytes; list metadata matches any element; `totalRecords` counts data rows; reloading an identical `~id` counts as a duplicate); fake-only error codes LABEL_CONFLICT, NO_SOURCE_FILES, UNSUPPORTED_QUERY.

RISKS: `[U]` behaviours unverified until `RequiresAws` suites run under separate approval; contract suites have no AWS subclass yet; MINOR-1 and MINOR-2 only design text and test plans until the loader orders; orchestrator `sbt -batch check` not run; the example config ships in the storage jar (placeholders only).

MANUAL ACTION REQUIRED: None.
BLOCKED-ON OWNER: None.
BLOCKED-ON EVIDENCE: None.
NEXT GATE: Orchestrator `sbt -batch check` (§8.2), then code-reviewer review of S7-1, then work order B7.
```
