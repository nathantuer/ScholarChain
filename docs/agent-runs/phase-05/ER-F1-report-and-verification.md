# ER-F1: agent report and orchestrator verification, 2026-11-18

Assembled by the orchestrator. This is not human acceptance.

## Agent report (entity-resolution-engineer), summarized

- **STATUS: COMPLETE** (unverified until §8.2).
  - Editing ran 22:52:24–23:08:03 CST, about 16 minutes, with no gaps.
  - Two `entityResolution/test` runs, both `Passed: Total 574, Failed 0`.
  - No guard blocks. No core change.
- **Created:** `cluster/SharedIdMerge.scala`.
- **Modified:** `cluster/Clusters.scala`, `cluster/CanonicalResearchers.scala`, `resolve/Resolved.scala`, `ResolveRun.scala`, `CanonicalResearcherSuite`, `ResolvedSuite`, `ResolveRunSuite`, and ER.md (new §12.7, plus §12.4, §12.6, §13.1, §13.4 and §13.7).
- **Merge rule** `er-cluster-v1:merge-shared-verified-id`:
  - Works merge first, on a shared verified record work ID, joined transitively. Each component is merged or refused as a whole.
  - Researchers merge after the researcher rewrites, grouped by the ID that the unchanged formula assigns (`idOf`, extracted unchanged).
  - A merged cluster must pass `Clusters.violations`: one value per single-valued authoritative namespace, the same-work co-author rule, and K1.
- **Provenance.** Each merge is a `ClusterMerge` with rule, sharedIds, clusters, mergedCluster and size. It appears in `cluster-report.json` under `<level>.merges` and in manifest `policyVersions.cluster-merge`. Pairwise decisions are untouched.
- **Unmergeable cases** get `ClusterUnmergeable` with reason codes `UNMERGEABLE_CLUSTER_CONFLICT` (plus the §12.3 codes) or `UNMERGEABLE_UNVERIFIED_SHARED_ID`. The run exits 1 with the existing diagnostic and no run directory. Message prefixes are `*_COLLISION_UNMERGEABLE:`.
- **"Verified", per namespace (ER.md §12.7, PROPOSED):**
  - `r1:orcid` is always verified.
  - An `sr1:` with an OpenAlex A anchor is verified: it is authoritative, and an exact SAME in it is ACCEPTED with `state:verified`. The human may override.
  - Work `w1:doi`, `w1:arxiv` and `w1:openalex` are verified only if every carrying record holds that identifier, normalized.
  - `w1:dblp` and `wf1:` are not verified.
- **Agent's PROPOSED points for the human:**
  - OpenAlex A counts as verified.
  - A failing group is refused as a whole.
  - The label stays `er-cluster-v1`, since no successful run has used it.
  - Merge provenance lives in the cluster report and the manifest, not in the record schemas; no schema change.
- **Risks:**
  - Whether the real collisions merge is not yet measured (ER-F2).
  - A mention joined only by a merge has `matchDecisionId` None.
  - The transitive DOI component is untested.
  - `cluster-report.json` changes shape (DP-4 is open).

## Orchestrator verification

- **Path check:** exactly the 9 reported files are newer than the work order, all under `modules/entity-resolution/**`. `gold-set/` holds only `queue`.
- **Full check (§8.2):** see the ledger.
