# Re-review R-ER-B2-2 (code-reviewer, read-only), 2026-11-17

**Verdict: APPROVE.** ER-B2, as repaired by ER-B2R, may proceed to ER-C. This is an AI verdict, not human acceptance.

All 13 R-ER-B2 findings are resolved: 12 in code and tests, and NIT-7 deferred as P8. There is no BLOCKER and no MAJOR.

The reviewer confirmed that:
- input checks run before any output exists;
- decision logic is unchanged;
- the new summary and conflict-group fields are deterministic and do not depend on the output root.

## New findings (owner: entity-resolution-engineer; carried into ER-C1)

### MINOR-N1

The directory mode is set **after** the rename (ResolveRun.scala:574, 583-585). As a result:
- on a filesystem without POSIX permissions, every run exits 1 but still leaves a complete run directory, and write-once then blocks every rerun;
- the published directory is mode 700 for a short window.

**Fix:** set the mode on the temporary directory before the move, inside the cleanup `Try`.

### NITs

- **NIT-N1:** the cast in `ReadRecordTypes` is unnecessary; use `toList`.
- **NIT-N2:** the `beforeMove` hook is public. It could be `private[er]`.
- **NIT-N3:** the runner and the loader select directories separately. They agree under the core layout, but the "cannot drift" guarantee covers record types only.
- **NIT-N4:** test gaps:
  - that `skippedDirectories` does not depend on the curated root;
  - a non-empty `skippedDirectories`;
  - a non-zero `differingDuplicates`.
- **NIT-N5:** `inputErrors` is always 0 in a successful run.
- **NIT-N6:** `parseArgs` is outside the `try`, so an `InvalidPathException` escapes instead of giving exit 2.

## Policy questions

- **Q1:** Should a failure to set the mode be fatal, or skipped on filesystems without POSIX permissions?
- **Q2:** O10 P6 sets 755 regardless of the umask, so run directories are world-readable. Is that intended?
- **Q3:** O10 P3 fails the run even for an empty stray `run=` directory. Is that strictness intended?
- **Still open:** P4, P5, P7, P8, P9 and P10.
