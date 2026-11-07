# Dispatch 11 report: test-engineer (as returned, condensed; unverified until the orchestrator's §8.2 check)

STATUS: COMPLETE. OWNER: test-engineer. WORK ORDER: `repair-work-order-round2.md` §11 (NEW-L8): cross-module contract tests that check the committed dataset artefacts against core.

FILES CREATED (all under `tests/src/test/scala/scholarchain/tests/`):
- `DatasetArtefacts.scala`: a read-only helper. It finds the repository root by walking up from user.dir to the first directory with build.sbt, datasets/ and modules/core/, then finds and parses the real sidecars.
- `DatasetSnapshotLabelContractSuite.scala` (6 tests): sidecars present for dblp, openalex and crossref; each source_key is a core manifest key; each label passes `StableIds.isSnapshotLabel` and follows the S3a mapping for its label_kind; `StableIds.datasetSnapshot` = `ds1:<key>:<label>` and validates; each sample file exists and matches the sidecar.
- `DatasetSourceRecordIdContractSuite.scala` (5 tests): the IDs parsed from the samples equal the sidecar record_ids and count. DBLP keys are read by JDK regex from the ISO-8859-1 text (no DTD, no network); JSONL `id` and `DOI` are read with ujson. Every raw ID normalizes under core to the form computed by an independent oracle implementing the CONTRACTS.md §2.1 table. Normalized IDs pass `SourceRecordIds.check`, and normalizing again changes nothing. URL-form OpenAlex IDs are rejected by `check`. The OpenAlex and Crossref samples have the same set of normalized DOIs.
- `SnapshotLabelRegexDriftSuite.scala` (5 tests): exactly one `SNAPSHOT_LABEL_RE = re.compile(r"...")` in `datasets/scripts/dslib.py`, whose literal equals `StableIds.SnapshotPattern` (both read as text). CONTRACTS.md shows the pattern. The Python literal compiled with java.util.regex agrees with `isSnapshotLabel` on 26 probes. Core rejects `unresolved` in any case.

FILES MODIFIED: none.

COMMANDS: `sbt -batch "tests/testOnly scholarchain.tests.*"`: exit 0, 16/16. A compound `sbt -batch check > scratchpad/check.log; grep ... markTestRun ...` was **blocked by the guard** (test-marker heuristic, over-block B2); it was not rephrased, and the agent ran the route the guard names (`sbt -batch check`): exit 0.

TEST RESULTS: core 169/169; tests 16/16 (DatasetSourceRecordIdContractSuite 5, SnapshotLabelRegexDriftSuite 5, DatasetSnapshotLabelContractSuite 6); total 185, 0 failed, 0 ignored. `markTestRun: wrote .claude/.last-test-run (inputs-sha256=ea2f6d20188216ca75404714767a7f5724c645247eb4962a0e4bc095139b3c0c over 143 relevant files)`.

No real disagreement was found: the four real sidecars (crossref `api-2026-11-05`, dblp `rolling-2026-11-05` twice, openalex `api-2026-11-05`) pass; both regex literals are `^[A-Za-z0-9][A-Za-z0-9._-]*$`.

ASSUMPTIONS AND RISKS: `SnapshotPattern` is private, so it is read as source text (backed by behavioural probes); renaming or reformatting either declaration fails the test loudly. ORCID has no real sample, so it is not exercised. The manifest's YAML labels are not checked (no YAML parser on the tests classpath). dataset-engineer was still editing datasets/** during this run.
