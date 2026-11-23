# Agent report S7-5: storage-engineer, EntityLinkLoader (condensed; every command, count and finding kept)

Archived by the orchestrator. Private scratch paths are shortened to `<scratchpad>`. The session
stalled twice (stream watchdog) while waiting on background `sbt check` runs and was resumed twice
by the orchestrator before returning this report.

```text
STATUS: BLOCKED-ON
OWNER: storage-engineer
WORK ORDER: S7-5 (work-order-S7-5-storage-engineer.md)
```

Reason for BLOCKED-ON: code written and `sbt -batch storage/test` passed three times (451 passed,
0 failed, 4 ignored), but both of the agent's `sbt -batch check` runs were moved to the background by
the harness after 180 s and killed, so the definition of done was not observed. Blocked-on owner:
the orchestrator, to run `sbt -batch check` itself (§8.2).

## Files

- Created: `load/EntityLinkLoader.scala`; tests `load/EntityLinkLoaderSuite.scala` (24 tests),
  `fixtures/EntityLinkFixtures.scala`.
- Modified: `repo/EntityLinkCache.scala` (`EntityLink.evidenceIdsOmitted: Long = 0L`, validated
  >= 0, stored as `N` only when > 0; default omitted from canonical JSON so existing items keep
  their bytes; test added); `parquet/ParquetRows.scala` (`graphNodes`, `graphEdges` readers);
  `cli/StorageLoadMain.scala` (`load-entity-links`, in `Subcommands` and `Writing`); tests
  `ParquetSuites.scala` (GraphNode/GraphEdge schemas, round trip), `StorageLoadMainSuite.scala`
  (+2), `RuntimeRepoSuites.scala` (+1); `STORAGE.md` §3.9 (H7-1 A recorded), §4.2 (loader
  section), §12, §15 (S7-4, S7-5; §15.1 bullets; §15.2 "not implemented" bullet replaced by three;
  §15.3 fakes-only list). Nothing outside `modules/storage/**`; Neptune code unchanged (H7-1 A);
  nothing from H7-2.

## Commands

- `sbt -batch "storage/compile"`: exit 0.
- `sbt -batch "storage/test"` run 1: exit 0, Total 451, Failed 0, Errors 0, Passed 451, Ignored 4.
- `sbt -batch "storage/scalafmt; storage/Test/scalafmt"`: exit 0 (1 main, 1 test source reformatted).
- `sbt -batch "storage/test"` run 2: same totals.
- `sbt -batch check` attempt 1: backgrounded after 180 s, killed; no result.
- `sbt -batch "storage/test"` run 3 (foreground): same totals; EntityLinkLoaderSuite 24, 0 failed.
- `timeout 590 sbt -batch check`: exit 127 (`timeout` not installed); nothing ran.
- `sbt -batch check` attempt 2: backgrounded, killed. Log `<scratchpad>/s7-5-check2.log` has only
  the pre-test line `markTestRun: inputs-sha256=2bd4abfd…20a8 over 563 files before tests`; 135
  suites finished with 0 failed before the kill; the last lines were a stack trace from
  `scholarchain.spark.GraphRun.execute` with no suite result after it (not established whether
  expected test output).
- Read-only: `ps`, `grep`, `git status --short`.
- **Guard block (B10)** on a Bash python3 heredoc editing STORAGE.md: "BLOCKED by
  guard-dangerous.sh: Bash command could write, move, or delete .claude/.last-test-run. Only the
  build task markTestRun may update it after tests pass (D4)". Not retried in Bash; the same edits
  were made with the Edit tool, as the common rules prescribe for Markdown.

## Design choices

- **Sources:** the run's `S3` load manifest, filtered to `nodes/type=researcher`,
  `nodes/type=author-mention`, `edges/type=resolves-to` (window `all`, core `GraphLayout.dir`);
  only those files verified (marker, size, SHA-256) and read; a missing table fails with
  `SOURCE_TABLE_MISSING`. Reports, rejected records and the run manifest are filed under
  `target=dynamodb`; `manifestUri`/`manifestSha256` name the S3 manifest; parameter
  `entityLinks.sourceManifestTarget=S3`.
- **Links and evidence:** `mention:<am1>` cites the `ge1:` edge, its source evidence and its
  provenance record IDs (`md1:` when present, and `au1:`); `name:` per mention raw name cites that
  mention's evidence; `name:` (display name) and `orcid:` per researcher cite the researcher node's
  provenance record IDs. Status and display name always from the researcher node. Repeated
  (key, researcher) pairs collapse with the sorted union of evidence.
- **Evidence bound:** `EntityLinkLoaderConfig.maxEvidenceIds` default 1,000 (also the maximum),
  recorded as run parameter `entityLinks.maxEvidenceIds`. Groups (one per mention or researcher)
  are added whole in byte order of their ID while within the bound; the omitted count is stored
  on the item (`evidenceIdsOmitted`), counted in the report (`evidenceBoundReached`,
  `evidenceIdsOmitted`) with a WARNING `EVIDENCE_BOUND_REACHED`. A test shows 1,000 68-character
  IDs, a 2,048-byte key and a 1,024-byte display name fit under 300,000 bytes; under a smaller
  threshold the item is rejected `ITEM_TOO_LARGE` before any write.
- **Registry:** no occupant claim (the run is in every sort key; metric-cache precedent). `RUN#`
  and `loadRunIds` kept under a separate partition `DYNAMODB#<prefix>-entity-link-cache` (sharing
  the metric cache's would cause `REGISTRY_CONFLICT`). `ACTIVE` untouched.
- **Not derivable from Phase 6 outputs:** `dblp-pid:` and `openalex:` (curated-zone only); not
  built; documented in §4.2 and §15.2.
- **Validation (all or nothing before any write):** every item-4 rejection, plus
  `MISSING_PROPERTY`, `INVALID_IDENTITY_STATUS`, `IDENTITY_STATUS_MISMATCH`, `BLANK_ORCID`. A record
  rejected for itself does not also reject records referring to it. Reports never carry name text
  (`name:sha256=<16 hex>#<researcherId>`; tested).
- **Counters:** `ambiguousKeys`, `keysOverResultBound` (+ WARNING `KEYS_OVER_RESULT_BOUND`).

## Assumptions and risks (agent's)

- Phase 6 GraphNode/GraphEdge Parquet has the core field shapes; the S3 manifest lists those
  tables under the `GraphLayout` folders; entity-link reports filed under `target=dynamodb`.
- Tested only on fakes; never read Spark- or EMR-written GraphNode/GraphEdge files; e301 volumes
  not measured.
- Rejected-record order follows hash-map iteration (reproducible, not sorted); writes are sorted.
- `IDENTITY_STATUS_MISMATCH` and `BLANK_ORCID` could fail a real load on inconsistent Phase 6 data.
- The runtime must check the entity-link `RUN#` state, since `ACTIVE` stays the metric cache's.
- Manual action: the orchestrator runs `sbt -batch check`; no AWS load without separate approval.
- Next gate: orchestrator check, then code-reviewer.
