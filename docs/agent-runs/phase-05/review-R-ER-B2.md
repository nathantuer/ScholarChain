# Review R-ER-B2 (code-reviewer, read-only), 2026-11-17

**Verdict: REQUEST-CHANGES.** One MAJOR, five MINOR and seven NIT findings; no BLOCKER. This is an AI verdict, not human acceptance.

## Verified correct

- **Arguments and exit codes:** the arguments and exit 2 are tested in 13 cases.
- **Output files:**
  - The JSON Lines are canonical and sorted by decisionId, every decision is re-validated, and `_SUCCESS` follows the part file.
  - The write is atomic: a sibling temporary directory is renamed into place, and an existing target gives exit 1.
- **Manifest:** validated, written as one canonical line, with `parentRunIds`, `policyVersions`, `parameters` and the ds1 IDs.
- **Determinism:** canonical rendering, sorted groupBy results, gzip MTIME 0; only the manifest depends on the output root.
- **Other checks:**
  - NIT-R2 is done and pinned.
  - The carry-overs MINOR-F, MINOR-G, NIT-B and NIT-C are done.
  - The summary arithmetic is consistent: unresolved mentions 6,240/20,935 = 0.298.

## Findings (owner: entity-resolution-engineer)

### MAJOR-1: the manifest `inputs` leave out most of the record types the run reads

- `InputRecordTypes` lists 4 types (ResolveRun.scala:197-200). `CuratedIndex.load` also reads person-records, mention-teams, mention-authorships, source-mention-attributes, source-work-attributes, venues and institutions (CuratedIndex.scala:477-509), and these feed the outcomes.
- CONTRACTS.md:1010-1011 requires the inputs the run read.
- The test locks the defect in (ResolveRunSuite.scala:267-269).
- Root cause: the orchestrator's work order listed only four record types.

### MINOR findings

- **MINOR-1:** `startedAt` is set to `decidedAt`, not the real start of the run (CONTRACTS §3.7).
- **MINOR-2:** I/O exceptions outside the `write` `Try` (load, walk, createDirectories) escape `execute`, so the run exits 1 only through JVM default handling, with no `error:` message. No test covers corrupt input.
- **MINOR-3:** incomplete (`_SUCCESS`-less) directories of the selected run are skipped and the run exits 0. Blank lines, `duplicateCandidates` and `differingDuplicates` are missing from summary.json.
- **MINOR-4:** the run directory is created with mode 700, which is undocumented.
- **MINOR-5:** test gaps:
  - "no candidates directory" never checks `err2`;
  - no test covers an invalid line giving exit 1, partial-write cleanup, or an incomplete candidates directory;
  - the "no temp" check misses an empty leftover directory.

### NIT findings

- **NIT-1:** the summary takes the path from `rulesFired.head`; it should use `find(_.startsWith("path:"))`.
- **NIT-2:** the match-candidates presence check is a URI substring test.
- **NIT-3:** write-once has a time-of-check/time-of-use gap; leftover `_tmp-run=` directories are undocumented.
- **NIT-4:** ER.md §5.1 `EXACT_INVALID_<NS>` should say "in another namespace".
- **NIT-5:** ER.md:17 does not name every `er-pipeline-v1` line.
- **NIT-6:** the conflict-groups.json fields are undocumented; `level` is an enum `toString`; there is no run or input reference.
- **NIT-7:** `CodeVersion` is a hand-maintained literal.

## Policy questions

- **P1:** should the manifest `inputs` list every record type the run reads? (Decides MAJOR-1.)
- **P2:** should `startedAt` be the logical `decidedAt` or the real wall-clock start?
- **P3:** should an incomplete directory fail the run?
- **P4 (DP-4):** should there be a top-level completion marker, given that S3 has no atomic rename?
- **P5 (DP-4):** `part-00000.jsonl.gz` or the core convention `part-r-NNNNN`?
- **P6:** what mode should the run directory have?
- **P7:** should a same-namespace INVALID value beside a SAME get a reason code?
- **P8:** should `codeVersion` record the git commit or build version?
- **P9:** should failed runs leave a manifest?
- **P10:** should `unresolvedRate` include CONFLICT?
