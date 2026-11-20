# ER-C2: resolved works, authorships with F9, runner integration (report and verification)

Assembled by the orchestrator. This is not human acceptance.

## Agent report (summary)

**Status: BLOCKED-ON DP-5.** The real-data deliverable is blocked. Everything else is done and tested on synthetic data.

Timing: editing 02:59 to 03:18; check finished 03:28. There was no stall.

### Files

- **New:**
  - `resolve/Resolved.scala`: `ResolvedWorks`, `Authorships`, `ReferenceCheck` (the F9 check) and `ClusterReport`
  - `ResolvedSuite.scala`: 15 tests
- **Modified:**
  - `Clusters.scala`: the O12 link-unchecked rewrite; `linkRefused`, `linkUnchecked` and `differingCopies`
  - `CanonicalResearchers.scala`: `buildAll` and `collisionsOf`; formulas unchanged
  - `ResolveRun.scala`: new outputs, manifest entries, and the collision diagnostic
  - `ResolveRunSuite.scala`: 2 new tests
  - `ClusterSuite.scala`: one rename
  - `ER.md`: new §13

### Outputs and layout

- `match-decisions/`: the pairwise decisions, before the cluster stage.
- `resolved-decisions/`: the decisions after the cluster stage.
- `canonical-researchers`, `resolved-works/resolved-works.jsonl.gz`, `authorships`, and a cluster report.
- The whole output tree is byte-identical across output roots, except `run-manifest.json` (synthetic test).

### Real runs e and f on HP5 run A

- Both exit 1 by design: `RESEARCHER_ID_COLLISION (DP-5 pending)`. No run directory is written.
- The two diagnostics are byte-identical. `<scratchpad>/er-c2-collisions.json` has sha256 `2422ee744e6ab55a02a6293027f93b7427c195a006394d8eb98939c2aa2eea8c`.
- **The collision (read by the orchestrator):** `r1:orcid:0000-0001-6885-5185` is issued to 2 clusters of 3 mentions each.
  - Both clusters carry `orcid:0000-0001-6885-5185` and `openalex:A5132602879`.
  - The pair `am1:8000a0d8…` / `am1:8d7a4a5c…` has cause `NO_DECISION_BETWEEN_CLUSTERS`: no candidate existed, so the two were never compared.
- **Cluster statistics** (unlabeled):
  - Researchers: 6,178 mentions, 2,106 clusters, 375 singletons, largest 36.
  - Researcher edges: 4,072 applied, 4,726 redundant, 125 refused (ORCID 76, OpenAlex A 72, same-work 49; the codes overlap).
  - Works: 1,421 sw1 records, 547 clusters, 87 singletons, largest 3.
  - Zero for outsideUniverse, linkRefused, linkUnchecked and differing copies.
- **NIT-3:** the pairwise code is unchanged, and the run-d part still hashes to `16391204…d5c3`. Run e wrote no part file, so the byte comparison is still owed. The cluster stage turns 125 ACCEPTED decisions into CONFLICT.

### Agent deviations

- It stopped its own `tail -f` helper processes with `pkill -f`; they only read scratchpad files.
- It reports "Passed 257, 255, 384, 34 and 34". The orchestrator's log shows four Scala suites plus 378 Python tests (see below).

### DP-4 points

- the ER-owned files `resolved-works` and `resolved-decisions`;
- the naming (P5);
- no run-level completion marker (P4);
- no identity lineage between runs.

## Orchestrator verification

- **Path check:** 8 files, all under `modules/entity-resolution/`, plus the marker. No gold-set path. No sbt or tail process left.
- **Collision diagnostic:** read and confirmed. No run directory exists under `p5-er-run-e`.
- **§8.2:** `sbt -batch check > <scratchpad>/orch-er-c2-check.log 2>&1`, run 03:32:12 to 03:42:10 CST. **Exit 0**, 588 s.

  | Suite | Passed | Failed |
  |---|---|---|
  | Python | 378 | 0 |
  | core | 384 | 0 |
  | hadoop | 257 | 0 |
  | entity-resolution | 255 | 0 |
  | tests | 34 | 0 |

  markTestRun wrote `inputs-sha256=bab76c149833009a20d83d0cda7623a883a8896d90e98ff3fc058a64b7dfb5fe` over 360 files, equal to the agent's.

## Next

- Review R-ER-C2 (code-reviewer, synthetic scope), now.
- Real runs: after the human decides DP-5.
