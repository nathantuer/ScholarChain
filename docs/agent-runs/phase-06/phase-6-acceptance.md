# Phase 6 acceptance evidence (README :1335-1348)

Assembled by the orchestrator on 2026-11-22 (local) / 2026-11-23 (UTC). **The gate decision is the
human's** (`docs/agents.md` §4 and §6). This file states what the evidence shows; it does not accept
the phase.

## Required runs (README :1335)

| Requirement | Evidence | Status |
|---|---|---|
| `sbt check` | Orchestrator `sbt -batch check`: exit 0, 1,578 tests, 0 failed, marker `1d88e7e9…ac8fd` (`readiness-report.md`, `progress-ledger.md`). No relevant file (§8.1) changed since: a newer-than-marker scan of the relevant paths was empty on 2026-11-22, and every later change is Markdown, Terraform, scripts or `docs/agent-runs`. | PASS |
| Local or small-cluster Spark integration test | GraphRun suites in `sbt check`; local real-data runs 1-6 (SPARK.md §9); runs 5 and 6 agree in 124 of 127 folders | PASS |
| Bounded EMR Spark run | Run e301: step exit 0, cluster `TERMINATED` / `ALL_STEPS_COMPLETED`, about $0.12 estimated, 1 attempt (`emr-run-report-e301.md`, `emr-run-e301/evidence-e301.txt`) | PASS |
| README :1336 report | `emr-run-report-e301.md` §3-§5; SPARK.md §8 and §9a | PASS |

## Gate (README :1339-1348)

| Gate item | Evidence | Status |
|---|---|---|
| Spark performs real distributed transformations and graph analytics | YARN client mode; 1 executor (3 cores) on a host different from the driver's; 1,120 jobs, 1,288 stages, 11,009 tasks, 0 failures (evidence §5); every analytics job's counters | PASS |
| No complete graph is collected to the driver | SPARK.md §8 driver-side action inventory; R-FINAL-06-2 APPROVE; code unchanged since | PASS (prior review) |
| Distinct coauthor counts and pair weights pass small known-graph tests | `CoauthorshipSuite`, `ResearcherMetricsSuite` in the passing `sbt check`; R-FINAL-06-2 | PASS |
| Components, communities, paths and k-core demonstrated on hand-checkable fixtures | `ComponentsSuite`, `CommunitiesSuite`, `PathsSuite`, `KcoreSuite`; SPARK.md §8c-§8g | PASS |
| Every bridge measure defined, with limitations stated | SPARK.md §8f | PASS |
| Time windows explicit in outputs | `window=` partitions; `windowLabel`, `windowStartYear` and `windowEndYear` columns; run-manifest window parameters | PASS |
| Partition and shuffle behavior documented | SPARK.md §5.3, §8a.6, §8d.5 and per-job shuffle notes; observed partition histogram and shuffle totals (run report §3, SPARK.md §9a) | PASS |
| Code review returns APPROVE | Code: **R-FINAL-06-2 APPROVE**. EMR evidence: R-EMR REQUEST-CHANGES → R-EMR-2 REQUEST-CHANGES → **R-EMR-3 APPROVE** (0 findings; `review-R-EMR-3.md`) | PASS |

**EMR output validation:** content-identical to local reference run 5. 118 of 127 folders are
identical; the 9 differences are run IDs, storage URIs, timing and plan text, and Parquet byte
encoding. All 330 counters are equal; all 111 unresolved mentions are equal; the marker re-verifies
982 of 982 files. Stated limitations:
- the comparison covers row content, not Parquet schemas or footers;
- the causes of 5 non-uniform Parquet byte deltas are not established.

**Orchestrator summary: every README :1335-1348 item is satisfied by the evidence. Recommended:
PASS, subject to the human's gate decision.** On §8.2: the orchestrator did not rerun
`sbt -batch check` in this round. No relevant file changed since the passing run `1d88e7e9…`, and
the human asked to avoid full test reruns. This is recorded as a deliberate reliance on marker
freshness.

## Open items (do not block the gate unless the human decides otherwise)

1. **Human: `emr-run` teardown** (README §6.1). The terminated cluster is still in `emr-run` state.
   Agents may not run destroy (D2; the guard blocks the text).
2. **Human: end-of-phase cleanup** (README §6.2-§6.3): empty the bucket (this deletes the event logs
   and outputs in S3; local copies are under `<private-backup>/p6-emr-e301`), then destroy `base`.
   This is a human data-deletion decision. `base` costs cents while it stays.
3. **Human: ratify `CLAUDE.md` rule 10 and the `docs/agents.md` §5 row** (Git policy, F-GIT-1), then
   restart the session. The guard's push message is stale. A structural deny rule for commit, tag
   and history rewrite is an optional, separate constitutional proposal.
4. Carried forward:
   - shellcheck is not installed;
   - the guard over-blocks read-only inspection commands (factory-engineer);
   - there is no read-only AWS profile (the preflight ran under a full-access role);
   - the R-P1-2 NIT on the preflight `.ID` projection is still open (the line 6 NIT was fixed in I7).
5. **Phase 7 notes:**
   - stored references use the `s3a://` scheme, so loaders that use the AWS SDK map it to `s3://`;
   - Neptune scope for AuthorMention and RESOLVES_TO is decided in Phase 7;
   - SPARK.md §8l.
