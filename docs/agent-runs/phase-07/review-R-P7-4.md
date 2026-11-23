# Review R-P7-4: code-reviewer, focused re-review of repair-04 (EntityLinkLoader)

Archived by the orchestrator (condensed; verdict, check answers and every finding with its evidence
kept). Work order: `work-order-R-P7-4-code-reviewer.md`. Read-only; no commands run.

**VERDICT: APPROVE** (0 BLOCKER, 0 MAJOR, 0 MINOR, 2 NIT). "I approve the schema and failure
handling of the EntityLinkLoader follow-up after repair-04. This covers the STORAGE.md §12 gate
'Reviewer approves schema and failure handling'." The reviewer relied on the orchestrator's
`sbt -batch check` (exit 0, 2,045 passed, `a5f21b1c…513b`) and did not observe it.

## Checks

1. **Each finding fixed as claimed** (verified in code). MINOR-1: `EntityLinkLoader.scala:395-404`
   (`BLANK_ORCID` then `ORCID_NOT_NORMALIZED`), STORAGE.md:802-805, tests Suite:484-506. MINOR-2:
   STORAGE.md:888-897 and :1947-1953; behaviour unchanged (461-462). MINOR-3: Suite:476-482
   (`BLANK_ORCID`), :464-472 (edge-level `IDENTITY_STATUS_MISMATCH`, edge branch 443-446 proven),
   :508-524 (`INVALID_ENTITY_LINK`, branch at 555 kept). NIT-1: 534-538, 646-668; tests
   Suite:235-254, 256-274 (recomputed by hand). NIT-2: STORAGE.md:811-812, :636, :670-673;
   `NeptuneFileSets.scala:14-18`. NIT-3: `LoadSupport.scala:250-258`, opt-in at 163-164; tests
   Suite:401-433, 435-453. NIT-5: comment 524-526; test retitled Suite:650.
2. **Shared LoadSupport change safe:** `sortRejected: Boolean = false` last, defaulted (:159); only
   `EntityLinkLoader.scala:235` opts in; MetricCacheLoader (:140) and VectorLoader (:211-216)
   unaffected; NeptuneLoader has its own `finish` (:665). Other loaders unchanged.
3. **NeptuneFileSets:** `All` (:101-112) still only the ten researcher-level types; `of` (:135-141)
   rejects any other folder. No AuthorMention or `RESOLVES_TO` (checked against content; untracked,
   so no diff).
4. **`ORCID_NOT_NORMALIZED` sound:** valid upper-snake code (`IssueCodes.scala:75-80`); fixed-text
   detail (:401; Suite:498); cannot reject Phase 6 ORCIDs (`CanonicalGraphJob.scala:284, 495`;
   `Validation.scala:172-177`; `ExactIds.scala:105`; `Namespaces.scala:89-107`).
5. **Removed branch was unreachable** (grouping by (lookupKey, researcherId) at :527; kind fixed by
   prefix; status and name from one researcher); differing duplicates still rejected at node and
   edge level (`distinct` 353-376; Suite:401-416).
6. **No new defect** beyond NIT-A and NIT-B; NIT-4, NIT-6, NIT-7 still open as directed. A
   researcher rejected for its ORCID causes no cascade (Suite:496).

## Findings (owner: storage-engineer; left open, ruling O17)

- **NIT-A `INVALID_ENTITY_LINK` detail can echo a source record ID.** `EntityLinkCache.scala:65`
  (`'$e' is not a stable ID`) passes through `safeDetail` (`EntityLinkLoader.scala:680-682`;
  asserted Suite:523). Off-contract provenance citing a DBLP key such as `journals/cacm/Carberry23`
  would put a surname into the report, against "Reports carry stable IDs and counts only"
  (scaladoc 111-112, STORAGE.md:898). Only off-contract input (Phase 6 researcher provenance is the
  node ID plus `md1:` IDs). Fix: fixed-text or hashed detail.
- **NIT-B retitled test does not check "nothing is written" for `MANIFEST_NOT_FOUND`**
  (Suite:650-658; only `n` checks table and ledger).

Reviewer's risks: fakes only; ORCID and identity-status checks not run against e301 Parquet;
MINOR-2 policy open (human, before Phase 14); NIT-1 changed which IDs bounded items keep (no real
load exists).
