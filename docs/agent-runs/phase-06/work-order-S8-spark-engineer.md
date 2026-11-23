# Work order S8: spark-engineer, record the bounded EMR run in SPARK.md

**Authority:** `decision-register.md`, round 4 ("after the run, all permitted verification, output
validation, reviews and documentation"). Budget: 20 minutes. Documentation only.

**Allowed write:** `modules/spark/SPARK.md` only. It is Markdown outside §8.1 rule 2, so it is not
relevant to the test marker: do **not** run sbt.

**Source of truth (read, do not change):** `docs/agent-runs/phase-06/emr-run-report-e301.md` and
the files in `docs/agent-runs/phase-06/emr-run-e301/`. Do not invent numbers; copy only from those
files. Redact the account ID (it is not in those files; keep it that way).

## Changes

1. **New section "9a. Bounded EMR run e301 (README :1335-1336)"**, placed after §9 and before §10.
   Keep it short (about 30-50 lines):
   - cluster, release, nodes, step command, run ID, the UTC timeline, the cost estimate;
   - distributed execution: YARN client mode, 1 executor with 3 cores on the core node; jobs,
     stages, tasks, 0 failures; the tasks-per-stage histogram; shuffle totals;
   - the comparison with local run 5: 118 of 127 folders identical; the 9 differences and why each
     is an artifact (copy the table rows' substance); 330 counters identical; the marker re-verified
     (982 files, 0 mismatches);
   - the R-I6 F4 items now observed (S3A on the client-mode driver, the event-log folder, the
     security-group rules, scala-library 2.13.17);
   - a pointer to the run report for the full README :1336 item list (graph, component, community
     counts, distributions, paths, windows, violations, output paths). Do not duplicate it all.
2. **Line ~44** ("multi-process execution is left to the EMR run"): say that the EMR run e301 did
   this (§9a).
3. **Line ~88** ("Not verified on a cluster (the EMR run has not happened)"): replace with what was
   observed in e301. Keep the S3A rename caveat that follows.
4. **Line ~1730 "Not done"**: the bounded EMR run is done (§9a). `local-cluster` stays not done.
5. **§8l (notes for Phases 7 and 8):** add one bullet: stored references (`textRef`, load-manifest
   `path`) carry the scheme the job wrote with (`s3a://` on EMR). Loaders that use the AWS SDK map
   `s3a://` to `s3://`.

## Forbidden

Any other file; any code or test change; sbt; AWS calls; Git writes.

Report with the contract in `docs/agents.md` §7, including the diff stat.
