# Work order P6-0: hadoop-engineer, regenerate the HP5 run A curated outputs (run only)

**Authority:** G6-0 (decision-register.md, 2026-11-21). **No repository file changes.** You write only under `<scratchpad>/p6/`. No AWS and no network.

## Why

In the Phase 5 run A tree (`<scratchpad-A>/p5-real-run-a`), `curated/mention-pair-candidates/` and the OpenAlex and Crossref `curated/topics/` folders have no files, although `counters.json` reports `MENTION_PAIR_CANDIDATES` 15,929 and lists those paths. Phase 6 needs them.

## Steps

1. **Configuration.** Recreate the HP5 configuration exactly as `modules/hadoop/HADOOP.md` "Phase 5 evaluation run" (about :2397-2420) documents it, changing only `output-root` to `file://<scratchpad>/p6/hadoop-run-r`. Write it to `<scratchpad>/p6/hp5-run-r.conf`.
2. **Run** the documented command from the repository root, with `S=<scratchpad>/p6`, the same four `--input` values, `--run-id run1:5a1e3c00-0000-4000-8000-000000000005` and `--started-at 2026-11-16T00:00:00Z`. Use `T=<scratchpad>/p6/hadoop-run-r-hadoop` for the local runner directories. Log to `<scratchpad>/p6/hadoop-run-r.log`. Run it once; at most one retry, only for a clear environmental failure.
3. **Verify**, and report each result exactly:
   - (a) exit status; reject line totals per job;
   - (b) `curated/mention-pair-candidates/.../run=run-5a1e3c00-0000-4000-8000-000000000005/`: `_SUCCESS` present, part-file names, total record lines (expected 15,929), sha256 of each part file;
   - (c) the `topics` folders for openalex and crossref: `_SUCCESS`, files, line counts;
   - (d) `counters.json`: `MENTION_PAIR_CANDIDATES`, `EMITTED_PAIRS` and `MENTION_AUTHORSHIPS` for `mention-pairs`;
   - (e) **byte comparison** of every file that exists in both trees (the new tree against `<scratchpad-A>/p5-real-run-a`, read only): list the files that are identical and the files that differ. Expected to differ only: `run-manifest.json`, `counters.json` and their `.crc` files (the embedded output root). For any of those that differ, also compare after replacing the output-root string with a placeholder;
   - (f) the sha256 of the two `match-candidates` part files against the recorded `2ba52a59…80cf64c0bf` (`part-r-00000`) and `f781b67a…3d57593e` (`part-r-00001`); print the full hashes;
   - (g) the list of files that exist only in the new tree.
   - Say "byte-identical" only for what the comparison establishes.

## Rules

- **Read only:** `<scratchpad-A>` and everything under it, and every Phase 5 output. Never write, move or delete there.
- **Writes:** only `<scratchpad>/p6/`. No repository edits, no `git` writes.
- **No labels:** never open `gold-set/labels/` or the private queue root.
- **Before running sbt,** check with `ps` that no other sbt JVM is running; if one is, wait.
- **Budget:** 30 minutes, hard.
- **Guard blocks:** report verbatim; never retry them.
- **Report:** the report contract in `docs/agents.md` §7, with every command and its exit status.
