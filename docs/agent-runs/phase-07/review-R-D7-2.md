# Review R-D7-2 (code-reviewer, 2026-11-23): APPROVE (0 BLOCKER, 0 MAJOR, 2 MINOR, 3 NIT)

Re-review of `modules/storage/STORAGE.md` after S7-0R2. Read, Grep and Glob only. Every R-D7
finding (M1-M3, m1-m10, n1-n6) is verified fixed as rulings O9 direct, with line evidence; the
reviewer recomputed the H7-1 figures (29,300 loaded; +42.2 % for option B; +0.76 % for option C);
every new AWS fact is `[V<n>]` matching `aws-docs-verification.md` or `[U]` in §14 items 20-27;
no line over 100 characters.

| # | Severity | Finding (owner: storage-engineer) |
|---|---|---|
| MINOR-1 | MINOR | Reconciliation's "recorded" set (`RUN#.loadRunIds`, :250-251) is written only at the end of an invocation (step 5, :235), so a crashed invocation's load IDs look untracked and repeated attempts give `AMBIGUOUS_LOAD` (fail-closed friction). Fix: append the invocation to `loadRunIds` (or the occupant history) before the first load request; test a crash after submit and before step 5. |
| MINOR-2 | MINOR | `abandon-load` on a still-live holder (:865-867, :888-890): steps 3-4 never re-check the occupant, so two same-run loaders can run. Fix: before each `StartLoaderJob` and each `PutVectors` batch, a strongly consistent GetItem confirms `state = LOADING AND loadRunId = :me`, else stop `OCCUPANT_LOST`; or `abandon-load` refuses unless the holder is stale. Test either. |
| NIT-1 | NIT | :168-169 "a later attempt ends in 200 or 412": a retry can also get 409 or a server error and run out of attempts. |
| NIT-2 | NIT | :246-247 "No match: resubmit": whether a just-accepted load appears in `ListLoaderJobs` at once is not stated; add to §14 item 22. |
| NIT-3 | NIT | :1362 tests "expired TTL items still readable" while no table uses TTL (:791); keep only if transient items are expected. |

Reviewer risks: `[V]` claims checked only against the verification file (O8); `[P6]` figures not
re-read (private path), arithmetic checked; `[U]` behaviours stay unverified until `RequiresAws`
tests run under a separate human approval.

**Orchestrator disposition (O10):** design approved for implementation. MINOR-1 (append before the
first load request), MINOR-2 (per-submission occupant re-check with `OCCUPANT_LOST`) and NIT-1 to
NIT-3 are routed to storage-engineer inside work order S7-1 (STORAGE.md text) and implemented in the
loader orders.
