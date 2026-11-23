# repair-04: storage-engineer, R-P7-3 findings on EntityLinkLoader (report condensed; every command, count and finding kept)

Work order: `work-order-repair-04-storage-engineer.md`. Findings: `review-R-P7-3.md`.

```text
STATUS: COMPLETE (agent's claim; full sbt check not run by the agent, as the order says)
OWNER: storage-engineer
```

## Files modified

`load/EntityLinkLoader.scala`, `load/LoadSupport.scala`, `graph/NeptuneFileSets.scala` (comment
only), test `load/EntityLinkLoaderSuite.scala`, `STORAGE.md`.

## Findings

- **MINOR-1 fixed:** a researcher `orcid` not equal to `ExternalIds.normalizeOrcid` of itself is
  rejected before any write as `ORCID_NOT_NORMALIZED` (fixed-text detail, never echoes the ORCID);
  `BLANK_ORCID` checked first. STORAGE.md §4.2 and §15.2: `orcid:` keys hold the normalized
  hyphenated ORCID; callers normalize before lookup. Tested: URL form, unhyphenated, leading space,
  wrong check character each rejected for that researcher only; normalized form loads; a URL-form
  lookup returns nothing.
- **MINOR-2 documented, behaviour unchanged:** STORAGE.md §4.2 and §15.2: any
  `MENTION_WITHOUT_WORK` or `MENTION_WITHOUT_RESEARCHER` violation in a Phase 6 run fails
  `load-entity-links` with `MENTION_WITHOUT_RESOLVES_TO`; operators check the Phase 6 violation
  counters first; the policy is an open human decision before Phase 14.
- **MINOR-3 fixed:** tests reach `BLANK_ORCID`; the edge-level `IDENTITY_STATUS_MISMATCH` branch
  (edge with status SINGLETON rejected, recordId the edge ID); loader-level `INVALID_ENTITY_LINK`
  (reachable: core accepts researcher provenance citing a DBLP record key, which `EntityLink.errors`
  rejects as non-stable-ID evidence), so the branch is kept.
- **NIT-1 fixed:** `boundEvidence(lead = researcherId)` takes the researcher-node group first; bound
  test updated (bound 3: evidenceBoundReached 2, evidenceIdsOmitted 5); unit test for `lead`;
  §4.2 updated.
- **NIT-2 fixed:** `evidenceIdsOmitted` in the §4.2 attribute list; §3.9 heading and paragraph
  record H7-1 option A as a scoped deferral with option C reconsidered before Phase 14;
  `NeptuneFileSets.scala` comment reworded.
- **NIT-3 fixed:** `LoadBook.finish(sortRejected = false)` and `LoadBook.sortedRejected` (sort by
  reason, recordId, sourcePath; byte-wise UTF-8; stable). Only EntityLinkLoader opts in; the other
  loaders' order is unchanged. Tested (literal order, stored file order, sort unit test).
- **NIT-5 fixed:** unreachable item-level `DUPLICATE_KEY_CONFLICT` branch removed (comment
  explains why); misnamed test retitled "a manifest absent from the store, or of another target, is
  refused; nothing is written".
- **Left open:** NIT-4, NIT-6, NIT-7.

## Commands

- `ps` check: no sbt JVM running.
- `sbt -batch "storage/test"` (log `<scratchpad>/repair04-test.log`): exit 0.
- `sbt -batch "storage/scalafmt; storage/Test/scalafmt"`: both `[success]` (exit echo blank because
  of a pipeline; relied on the success lines).
- `sbt -batch "storage/test"` rerun after formatting (`<scratchpad>/repair04-test2.log`): exit 0,
  **Total 457, Failed 0, Errors 0, Passed 457, Ignored 4**; EntityLinkLoaderSuite 30 (24 + 6).
- No guard blocks.

## Agent's risks

Fakes only. The ORCID check rejects a whole load if Phase 6 ever emits a non-normalized ORCID
(not checked against e301 data; Spark reads ORCIDs from core-normalized records). NIT-1 changes
which IDs a bounded item keeps (no real load exists, so no stored items conflict). MINOR-2 remains a
policy gap until the human decides.
