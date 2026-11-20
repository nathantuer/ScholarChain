# Work order HP5: hadoop-engineer, local Hadoop run on the Phase 5 real evaluation sample

**Authorized by the human 2026-11-15** (`prompt.md` §5, and §2 "use the existing Phase 4 `MatchCandidate` outputs"; decision register H3, H8). Owner: hadoop-engineer, the only editing agent running. It is dispatched after the ER-A and DS1 reviews.

## Rules

- **Budget:** 45 minutes wall-clock, hard. Run `date` at the start and after every few steps. When over budget, stop and return FAILED or BLOCKED-ON, stating what is done.
- **Writes:** run outputs only under the session scratchpad. Repository writes, if any, only under `modules/hadoop/**`, with Edit or Write. **No code change is expected.**
  - If the existing parser or driver cannot process the new data, do not fix it in this order. Return BLOCKED-ON with the failing records, the error and a proposed fix, and the orchestrator will issue a repair order.
  - The one permitted repository edit is documentation only: a short `HADOOP.md` subsection with the exact evaluation-run command (described below).
- **Off limits:** no network, no AWS. Leave no background process. Do not stage, commit or push. Report guard blocks verbatim and never retry them. Keep Markdown and `.*` out of Bash command text.

## Read first

- `docs/agent-runs/phase-05/DS1-report-and-verification.md`.
- `datasets/dataset-manifest.yaml`, section `evaluation_sets.phase5-eval`, and the four data files with their `.provenance.json` sidecars under `datasets/eval/phase5/`. Take the snapshot labels from the sidecars.
- `modules/hadoop/src/main/scala/scholarchain/hadoop/pipeline/HadoopDriver.scala` (CLI) and `CONTRACTS.md` §8.1 (the Hadoop configuration file).
- `HADOOP.md`: the run layout and the counters.

## Tasks

1. **Configuration:** write a configuration file in the scratchpad (placeholders only, no secrets) with the default policy `refine-then-chunk-v1` and the same `max-block-size` (50) and `oversize-team-threshold` (100) as the Phase 4 acceptance sample runs. Record every value.
2. **Run** `HadoopDriver` with these inputs:
   - DBLP: `dblp-phase5-eval.real.xml`;
   - OpenAlex: both files;
   - Crossref: the one file;
   - a fixed run ID, `run1:5a1e3c00-0000-4000-8000-000000000005`;
   - a fixed `--started-at`, `2026-11-16T00:00:00Z`;
   - output root `<scratchpad>/p5-real-run-a`.

   Use the project's sbt runMain form for the hadoop module. Find the exact invocation from the build; use the Test configuration only if the driver needs the test classpath.
3. **Repeat** into `<scratchpad>/p5-real-run-b`, then compare the two curated trees byte for byte: list every file whose sha256 differs, expected none, ignoring only files documented as run-time dependent.
4. **Report:**
   - records read and rejected per source and job, with the reject reasons summarized and a few examples (DBLP-eval parse rejects are the key risk);
   - mentions and works per source;
   - exact-identifier occurrences per namespace;
   - candidate counts per kind (MENTION_MENTION, WORK_WORK);
   - the oversize and refined block counts, and pairs NOT_EMITTED, which bound recall loss from blocking;
   - the largest block;
   - the run time;
   - the sha256 of each `match-candidates` part file.
5. **Documentation (optional, doc-only):** a `HADOOP.md` subsection, "Phase 5 evaluation run", with the exact command and configuration values. Markdown under `modules/hadoop/` is not a test-relevant file (§8.1 rule 3), so no full check is needed for a doc-only change.
   - If you changed **any** non-Markdown file, run the full check in the foreground: `sbt -batch check > <scratchpad>/hp5-check.log 2>&1; echo "sbt exit=$?"`. The machine is currently slow, and recent checks took about 1500 s.

## Report

The §7 contract, plus:
- the exact commands;
- the configuration values;
- the counts table;
- the determinism comparison result;
- the output paths.
