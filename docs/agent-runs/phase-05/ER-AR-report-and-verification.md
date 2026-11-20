# ER-AR: report and orchestrator verification

## Agent run

- **Owner:** entity-resolution-engineer. **Work order:** `work-order-ER-AR-entity-resolution-engineer.md` (60 minutes, hard).
- **Wall clock:** 01:39:53 to about 02:03, about 23 minutes.
- **Stall:** the session stalled while it waited for its own background check: the 600 s stream watchdog fired, and the last message was "Waiting for the check to complete; no edits while it runs."
  - The orchestrator confirmed the check had finished (log ended "[success] Total time: 593 s").
  - The agent was resumed **for its report only**, with no edits and no rerun. This is the same handling as TE2 in Phase 4.

## Agent report (the agent's claims, summarized)

**STATUS:** COMPLETE.

| Finding | Change |
|---|---|
| MAJOR-1 | `ExactPolicy.decide` and `ExactDecisions.decide` now **require** the K1 report. If a shared value of an authoritative SAME is a K1 group key, the pair is **CONFLICT**: rule `er-exact-policy-v1:conflict-group`, reasons `EXACT_ID_CONFLICT_GROUP` and `…:<key>`. The a/b/c test and its researcher analogue pass. |
| MINOR-2 | Confusables are mapped before case folding, per letter run, including capitals. `ν→v` is removed; Greek capital Ν maps to N. |
| MINOR-3 | `featureCode: Option[Double]`: SAME 1, DIFFERENT -1, MISSING 0, INVALID omitted with the reason code. Binding for ER-B. |
| MINOR-4 | ORCID, OpenAlex A, Semantic Scholar author and OpenAlex W are single-valued. Multiple values give `EXACT_MULTI_VALUED_<NS>`, and a SAME in such a namespace never accepts on its own. |
| MINOR-5 | Matching values are recorded as reason codes `EXACT_SAME_<NS>:<value>`. The supplying `sw1:`/`am1:`/`src1:dblp:` records are cited in provenance. Occurrence keys are not stable IDs, so they wait for an ER-B2 sidecar. |
| MINOR-6 | `CuratedIndex.load(root, hadoopRun)` reads one run, and reports the runs it did not read, duplicate candidates with counts, and blank-line counts. |
| MINOR-7 | The missing tests were added. |
| NIT-8 | Semantic Scholar paper and corpus siblings never count against each other; a pair with that pattern gets no exact decision. |
| NIT-9 | `.git` before `/tree/…` is fixed, and old GitLab paths stop at route names. Percent-encoding is documented as not normalized. |
| NIT-10 | Documented. |

- **Version labels:** the v1 labels are kept and amended before first use. No run has written them, and ER.md §1 records this.
- **Tests:** entity-resolution 96: 72 earlier plus 24 new, including the new `ExactRepairSuite` (15).
- **The agent's check:** exit 0, 603 s; hash `1af7e8edbd84fa0a35d34bc4f964d85e7caa0e215d2fa78aadfd42258dc98119` over 339 files.

## Process deviations (recorded)

1. **Repository files were written through Bash** (Python scripts) for the first edits to four source files, against the work order's "Edit or Write" rule.
   - Those edits skipped the formatter hook. The agent ran `scalafmtAll` afterwards and `scalafmtCheckAll` was clean; the full check also runs the format check.
   - Bash writes are not path-fenced per agent (`docs/agents.md` §8, residual risks). The orchestrator therefore checked that no file outside `modules/entity-resolution/` changed after this order was written. Apart from the test marker (written by `markTestRun`) and HP5's earlier `HADOOP.md` edit, nothing did.
2. **One guard block, quoted verbatim:** "Bash command references a secret path (.env*, secrets/, private keys, credential files, Terraform state)". It was triggered by a Bash Python edit of `CuratedIndex.scala`. The agent did not retry it through Bash and made the change with the Write tool, which is the sanctioned tool for that write. The command named no secret; the cause is likely a guard text heuristic (not verified).
3. **The final check ran as a background command,** because the foreground Bash limit is 600 s. There were no edits during it.

**Mitigation for later orders:** dispatch prompts now say explicitly that file changes go only through Edit or Write, never through Bash scripts.

## Orchestrator verification

- **Paths:** see deviation 1. No `gold-set` path exists.
- **`sbt -batch check` (§8.2):** see the ledger entry.

**Not yet done:** a narrow code-reviewer re-review of the repairs.
