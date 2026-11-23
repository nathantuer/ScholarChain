# Phase 6 human gate

> **STATUS (2026-11-23): Phase 6 ACCEPTED by the human on 2026-11-23 (§7), with the noted output
> limitations (§3) and one billing caveat: the final AWS cost is PENDING BILLING UPDATE (§4).**
> Accepted commit: `5354372abdbf67c302d734f6defa43801d013864`. The human approved the `emr-run` plan
> `72d88fe2…e487`, ratified `CLAUDE.md` rule 10 and the `docs/agents.md` §5 Git row, accepted the
> remaining risks (§5), and retained the S3 bucket and `base` for Phase 7. Still to do (human only):
> record the final AWS cost when billing updates; restart the session so that the ratified rule 10
> takes effect (`CLAUDE.md` rule 8); commit and push this record. Phase 7 has not begun.
>
> Drafted by the orchestrator from the human's instructions of 2026-11-23. **Legend:** ☑ = completed
> (a check the orchestrator observed itself, or a decision the human explicitly stated) · ☐ = still
> outstanding.

- Phase: 6, temporal coauthorship graph and Spark analytics (README lines 1249-1348)
- Phase 6 commit: `5354372abdbf67c302d734f6defa43801d013864` ("Phase 6: temporal coauthorship graph
  and Spark analytics"), authored and committed by the human, equal to `origin/main` when checked
  on 2026-11-22 (local). This gate record is not part of that commit.
- Evidence summary: `phase-6-acceptance.md`; EMR run report: `emr-run-report-e301.md`; final
  reviews: `review-R-FINAL-06-2.md` (code, APPROVE) and `review-R-EMR-3.md` (EMR evidence, APPROVE).

## 1. README Phase 6 gate (README :1339-1348)

Agent reviews and automated runs are evidence for the human; they are not the human's approval. The
human's decisions are §3, §4 and §7.

| Gate item | Evidence | Kind |
|---|---|---|
| Spark performs real distributed transformations and graph analytics | `emr-run-report-e301.md` §3: YARN client mode, executor on a different host from the driver, 1,288 stages, 11,009 tasks, 0 failures (`emr-run-e301/evidence-e301.txt` §5) | Automated run |
| No complete graph is collected to the driver | `modules/spark/SPARK.md` §8; R-FINAL-06-2 | Agent review |
| Distinct coauthor counts and pair weights pass small known-graph tests | `CoauthorshipSuite`, `ResearcherMetricsSuite` in the passing `sbt check` (marker `1d88e7e9…ac8fd`) | Automated tests |
| Components, community assignment, path queries and k-core tests on hand-checkable fixtures | `ComponentsSuite`, `CommunitiesSuite`, `PathsSuite`, `KcoreSuite` | Automated tests |
| Every bridge measure is defined and its limitations are stated | `SPARK.md` §8f | Agent review |
| Time windows are explicit in outputs | `window=` partitions, window columns, run-manifest window parameters | Automated run |
| Partition and shuffle behavior are documented | `SPARK.md` §5.3, §8a.6, §8d.5, §9a; `emr-run-report-e301.md` §3 | Agent review |
| Code review returns APPROVE | R-FINAL-06-2 APPROVE (code); R-EMR-3 APPROVE (EMR evidence) | Agent review |

Required runs (README :1335): `sbt check` (exit 0, 1,578 tests; not rerun after the marker, and no
relevant file has been modified since by file time); local Spark runs 1-6 (`SPARK.md` §9); bounded
EMR run e301 (`emr-run-report-e301.md`).

## 2. EMR run e301 and infrastructure state

| Item | Record | Source |
|---|---|---|
| Cluster | `j-011248517OLQC0EIEAW0`, `TERMINATED` / `ALL_STEPS_COMPLETED`, ended 2026-11-23T00:32:14Z; step `s-05806261J3BB0A4B9UNV` exit 0 | ☑ Observed by the orchestrator, read-only, 2026-11-22 (local): 0 active EMR clusters, 0 EC2 instances in us-east-2 |
| Graph run | `run1:5a1e3c00-0000-4000-8000-00000000e301`; marker `_RUN_COMPLETE.json` SHA-256 `b53e254c239e27c101c4e94764cdeee1e8884a94e30264b2be726a9f459c52ef` | `emr-run-e301/evidence-e301.txt` §10 |
| `emr-run` Terraform state | Empty (`terraform state list` printed nothing) | ☑ Verified by the human (reported). The orchestrator cannot read Terraform state (floor 4) and did not observe it |
| `emr-run` plan | 1 to add, SHA-256 `72d88fe244b3e66caeaf4458211102e17d3051128be953a070c013ae5cfce487`; agent review R-I6 APPROVE | ☑ **Approved by the human (2026-11-23)** |
| S3 bucket `scholarchain-emr-run-5d293c4dd02bdbc760ec3dea19` and `base` | **Retained for Phase 7** (human authorization, 2026-11-23). Nothing is destroyed or emptied. Keeping them costs cents | ☑ Human decision |
| Local copy of results | `<private-backup>/p6-emr-e301` (983 graph-root files, event logs) | Orchestrator |

## 3. Human decision on the output results

The human's instruction of 2026-11-23, verbatim:

> "I personally accept the Phase 6 output results WITH NOTED LIMITATIONS: (1) the EMR/local
> comparison did not independently verify Parquet schemas or footers, and (2) five Parquet files had
> unexplained byte-size differences despite matching row content."

- ☑ **Output results: accepted with noted limitations** (human, 2026-11-23).
- **Limitation 1:** the EMR-to-local comparison (`CompareRuns`) compares row content as sorted,
  normalized JSON rows. Parquet schemas and footers were not independently compared.
- **Limitation 2:** of 728 Parquet file entries in the load manifests, 723 are 26 bytes smaller on
  EMR. Five differ by −309 (twice), +321, −24 and −25 bytes. Their row content matches. The cause
  is not established (`emr-run-report-e301.md` §4; `evidence-e301.txt`; review R-EMR-2).

## 4. Human approvals and the billing caveat

The human's instruction of 2026-11-23, verbatim:

> "I am the human reviewer and I explicitly approve the remaining Phase 6 human-gate items. I approve
> the emr-run Terraform plan 72d88fe2…e487, ratify CLAUDE.md rule 10 and the docs/agents.md §5 Git
> row, accept the documented Phase 6 output limitations and remaining risks, and authorize retaining
> the S3 bucket and base infrastructure for Phase 7."

1. ☑ **`emr-run` plan `72d88fe2…e487`: approved by the human (2026-11-23).** This approval is recorded
   after the run; the human executed the apply of that plan on 2026-11-23 (UTC).
2. ☑ **`CLAUDE.md` rule 10 and the `docs/agents.md` §5 Git row (work order F-GIT-1): ratified by the
   human (2026-11-23).** Under `CLAUDE.md` rule 8 they take effect after a session restart.
   ☐ Session restart (human).
3. ☐ **Final AWS cost: PENDING BILLING UPDATE.** Cost Explorer had not yet updated on 2026-11-23,
   and the Billing homepage earlier showed a partial figure (human-reported). Neither figure is the
   final cost. The orchestrator's estimate is about $0.12 (`emr-run-report-e301.md` §2); the target
   was about $3 including retries. Record the final figure when billing updates.

**Rule check (orchestrator):** the project rules allow formal acceptance with this caveat. The
Phase 6 human gate is the output-invariant decision (`docs/agents.md` §4), and §6 requires the human
to record gate decisions and commit hashes under `docs/agent-runs/`; both are done in this record.
No rule makes a confirmed bill a gate condition. `docs/agents.md` §5 requires escalation when cost
is "exceeded or unknown"; the human has been told, and every estimate is far below the target.

## 5. Remaining risks (accepted by the human, 2026-11-23)

- The two limitations in §3.
- Test freshness rests on file times. The orchestrator did not rerun `sbt check` after the marker
  `1d88e7e9…`, and the guard blocked an exact recomputation of the marker hash.
- The stage-plan text (`reports/plans/`) is only in the bucket and the local backup, not in the
  repository.
- The final AWS cost is not yet known (§4 item 3).
- Carried forward: shellcheck is not installed; the guard over-blocks some read-only commands; there
  is no read-only AWS profile; the R-P1-2 NIT on the preflight `.ID` projection is open.
- Phase 7 notes: stored references use `s3a://`, which AWS SDK loaders must map to `s3://`; Phase 7
  inputs are the e301 outputs in the retained bucket (`SPARK.md` §8l).

## 6. Human checklist

1. ☑ Output results accepted with noted limitations (§3).
2. ☑ `emr-run` Terraform state empty (human-verified); cluster terminated (orchestrator-observed).
3. ☑ Bucket and `base` retained for Phase 7; nothing destroyed.
4. ☑ `emr-run` plan `72d88fe2…e487` approved (§4 item 1).
5. ☑ `CLAUDE.md` rule 10 and the `docs/agents.md` §5 row ratified (§4 item 2).
6. ☑ Remaining risks accepted (§5).
7. ☐ Restart the session so that rule 10 takes effect.
8. ☐ Record the final AWS cost when billing updates (§4 item 3).
9. ☐ Commit and push this record yourself.

## 7. Acceptance statement

> I have reviewed the Phase 6 evidence summarized in this record. Output results: ☑ accepted with the
> limitations in §3. `emr-run` plan `72d88fe2…e487`: ☑ approved. `CLAUDE.md` rule 10 and the
> `docs/agents.md` §5 Git row: ☑ ratified. Final AWS cost: PENDING BILLING UPDATE. Risks in §5:
> ☑ accepted. S3 bucket and `base`: ☑ retained for Phase 7. I ☑ accept Phase 6, with the billing
> caveat.

- Reviewer: Nathan Tueres
- Date: 2026-11-23
- Accepted commit hash: `5354372abdbf67c302d734f6defa43801d013864`
