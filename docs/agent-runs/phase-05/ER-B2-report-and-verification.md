# ER-B2: local resolution run, outputs and run manifest (report and verification)

Assembled by the orchestrator. This is not human acceptance.

## Agent report (summary)

- **Status:** COMPLETE, in about 23 minutes (00:12:40 to 00:35:55). The session stalled after the check and was resumed for its report only.
- **Files:**
  - new: `ResolveRun.scala`, `ResolveRunSuite.scala` (6 tests);
  - modified: `PipelineRules.scala` (one descriptor line), `PipelineRulesSuite.scala`, `ScoringFeatureSuite.scala`, `ER.md`.
- **Runner:** `scholarchain.er.ResolveRun <curated-root> <hadoop-run> <out-root> <er-run-id> <decidedAt> <policy-version>`.
  - Every argument is required. Exit codes: 0 on success, 1 on a run failure, 2 on a usage error.
  - Outputs are written to a temporary directory and moved into place with one atomic rename.
- **Output layout** (O5 interim, not a core contract; DP-4 open):

  ```
  derived/entity-resolution/run=<run>/
    conflict-groups.json
    coverage.json
    run-manifest.json
    summary.json
    match-decisions/part-00000.jsonl.gz
    match-decisions/_SUCCESS
  ```

- **Real runs on HP5 run A** (`run1:5a1e3c00-0000-4000-8000-000000000005`):
  - entity-resolution run `run1:5a1e3c00-0000-4000-8000-0000000000e1`, `decidedAt` `2026-11-16T00:00:00Z`, policy `er-v1`;
  - 58,578 decisions per run, about 62 s and about 1.5 GB RSS each.

  `summary.json` (agent-reported; unlabeled counts):

  | Kind | Outcome | Exact-id | Deterministic | Probabilistic |
  |---|---|---|---|---|
  | MENTION_MENTION | ACCEPTED | 3,652 | 3,751 | 1,520 |
  | MENTION_MENTION | CONFLICT | 6 | — | — |
  | MENTION_MENTION | REJECTED | — | 1,629 | 4,137 |
  | MENTION_MENTION | UNRESOLVED | — | — | 6,240 |
  | WORK_WORK | ACCEPTED | 1,283 | 4 | 1 |
  | WORK_WORK | REJECTED | — | — | 36,351 |
  | WORK_WORK | UNRESOLVED | — | — | 4 |

  - LLM_ELIGIBLE: MENTION_MENTION 5,286, WORK_WORK 2.
  - Unresolved rate: mentions 0.298, works 0.000106.
- **NIT-R2:** `ConflictGroups.detect(index.occurrences)` is built from the same index, with tests.
- **Carry-overs:** MINOR-F, MINOR-G, NIT-B and NIT-C are done.
- **Digest:** `8979fd0a…b716` → `47477ab6730df09c465f266a59b0e362d3cdcf2a17cea7c0710ee5ee48c70320`, recorded as `policy.digest` in the manifest.
- **Guard block (agent):** a B3/B10 over-block on a read-only grep that contained glob words. Not retried.
- **Open:**
  - ER.md §5.1 claims an `EXACT_INVALID_<NS>` code beside a SAME; the code does not emit one.
  - The evidence sidecar (ER.md §6) is not delivered.
  - The run directory is created with mode 700.
  - `part-00000` and the `derived/` layout are interim (DP-4).

## Orchestrator verification

- **Path check:** 6 files, all under `modules/entity-resolution/`, plus the marker. No gold-set path, and no sbt process before the check.
- **Determinism, reproduced by the orchestrator:**
  - `part-00000.jsonl.gz` has sha256 `163912044e0aeb5c569e301de913fe59181f56397939b357ebe38d28d6ffd5c3` in both A and B.
  - `cmp` finds `summary.json`, `coverage.json` and `conflict-groups.json` identical.
  - `run-manifest.json` differs, as documented (`arg.output-root`).
- **§8.2:** `sbt -batch check > <scratchpad>/orch-er-b2-check.log 2>&1`, 00:39:12 to 00:48:30 CST, **exit 0**, 548 s.

  | Suite | Passed | Failed |
  |---|---|---|
  | Python | 378 | 0 |
  | core | 384 | 0 |
  | hadoop | 257 | 0 |
  | entity-resolution | 190 | 0 |
  | tests | 34 | 0 |

  markTestRun wrote `inputs-sha256=7c7f460e736f0cf53e2ac7d575fab7c0d2b5163938be8b7e82dd0b2d2224467a` over 354 files, equal to the agent's.

## Next

Review R-ER-B2 (code-reviewer).
