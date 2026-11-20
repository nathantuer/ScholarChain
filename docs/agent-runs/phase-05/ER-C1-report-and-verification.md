# ER-C1: clusters, cluster-conflict check, canonical researchers (report and verification)

Assembled by the orchestrator. This is not human acceptance.

## Agent report (summary)

- **Status:** COMPLETE. Editing ran 01:36 to 01:47. The session stalled after the check and was resumed for its report only.
- **Files:**
  - new: `cluster/Clusters.scala`, `cluster/CanonicalResearchers.scala`, `ClusterSuite.scala` (13 tests), `CanonicalResearcherSuite.scala` (10 tests);
  - modified: `ResolveRun.scala`, `input/CuratedIndex.scala`, `ResolveRunSuite.scala` (7 new tests), `ER.md` (§1, §11.2, new §12).
- **Clusters (`er-cluster-v1`):**
  - Union-find over ACCEPTED am1–am1 and sw1–sw1 decisions.
  - Edge order: verified first, then descending confidence, then decisionId.
  - Unmatched entities become singletons. The result does not depend on input order.
- **Binding conflict check:**
  - **Rules:** an edge is refused when the merged cluster would hold disjoint authoritative single-valued values, the same source work (co-authors), or members of a K1 group that disagree.
  - **DOI:** a DOI disagreement blocks only through K1.
  - **Rewrite:** a refused edge becomes CONFLICT with rule `er-cluster-v1:cluster-conflict`, the codes `CLUSTER_CONFLICT*` and `state:candidate`, and the causing members cited. It keeps its `md1:` and `policyVersion`.
  - The required chained two-key test passes.
- **Canonical researchers:**
  - `r1:orcid:` only when a verified exact ACCEPTED supports the cluster's single ORCID.
  - Otherwise `sr1:` through `IdentityAnchor.select` (OpenAlex A, then `am1:`; the DBLP PID is never used).
  - Fields are deterministic, and records are stable under permuted input.
- **Carry-overs:** MINOR-N1 (mode set before the move), NIT-N1, N2, N4 and N6 done; N3 and N5 documented.
- **Not done here:** the comparison against the HP5 part file. It is deferred to ER-C2, which owns the real runs.
- **Open for the human:**
  - (a) the `md1:` and `policyVersion` of rewritten decisions;
  - (d) unverified ORCIDs in `externalIds`;
  - (e) a refused work link does not demote the DB-M1 mention decisions that cited it;
  - the same-work rule misses co-authors on different source records of one paper.

## Orchestrator verification

- **Path check:** 8 files, all under `modules/entity-resolution/`, plus the marker. No gold-set path; no sbt process before the check.
- **§8.2:** `sbt -batch check > <scratchpad>/orch-er-c1-check.log 2>&1`, 02:02:01 to 02:11:29 CST, **exit 0**, 556 s.

  | Suite | Passed | Failed |
  |---|---|---|
  | Python | 378 | 0 |
  | core | 384 | 0 |
  | hadoop | 257 | 0 |
  | entity-resolution | 227 | 0 |
  | tests | 34 | 0 |

  markTestRun wrote `inputs-sha256=8b511f658fe65321eeb68222c169a04a4462e561bda3d9e8985ffcdb3d453f62` over 358 files, equal to the agent's.

## Next

Review R-ER-C1 (code-reviewer).
