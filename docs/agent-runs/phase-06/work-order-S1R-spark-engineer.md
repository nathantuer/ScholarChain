# Work order S1R: spark-engineer, repairs after review R-S1 and the check failure

**Authority:** G6-0. **Common rules:** `docs/agent-runs/phase-06/spark-common-rules.md` (binding). Review: `docs/agent-runs/phase-06/review-R-S1.md` (read it). **Budget: 60 minutes, hard.**

## Check failure (fix first)

Both the orchestrator's `sbt -batch check` and a Stop-hook check failed with:

> `GraphRunSuite.end to end: GraphRun writes the layout, manifest, reports and a verifying marker … java.util.concurrent.TimeoutException: test timed out after 30 seconds` (35.5 s)

MUnit's default per-test timeout is 30 s, and the test runs close to it, longer under load. Set an explicit `munitTimeout` (for example 5 minutes) on the Spark suites that run full jobs (GraphRunSuite, CanonicalGraphJobSuite, and the later job suites). Keep fixture sizes small. Report the test's duration.

## Repairs

1. **F1 (MAJOR), tests that make each behaviour fire,** with values written out by hand:
   - (a) a fixture with a mention that has no authorship (expect one `MENTION_WITHOUT_WORK`), and one with a mention held by no researcher (expect one `MENTION_WITHOUT_RESEARCHER`), each with the exact violation fields;
   - (b) a GraphRun-level test: an invalid input line stops the run with exit 1 and writes nothing under the graph root;
   - (c) a discovery test: a wrong policy version in the entity-resolution or Hadoop manifest fails, with no output;
   - (d) a work whose members have no `recordWorkId` equal to the `resolvedWorkId`, so the "smallest member" title and venue fallback is exercised. Write the expected titles as literals (no runtime `compareUtf8` in expectations);
   - (e) recommended: a CONFLICT-only `SINGLETON_UNDECIDED` case, and `RESOLVED_WORK_YEAR_INVALID_IGNORED` through `workInfo` on hand-built rows.
2. **F2:** use core `RunCompletion.countLines` as the single definition. Either decompress each file and call it (the inputs are small; document the memory bound), or keep streaming but match core exactly. If you stream, fix the sign-extension bug (keep the last byte as a `Byte`, track non-emptiness separately) and add a test that compares your result with `RunCompletion.countLines` on cases including a final byte ≥ 0x80 and no trailing `\n`.
3. **F3:** an `EDGE_ENDPOINT_MISSING` violation's provenance cites the dropped edge's `sourceEvidenceIds`, not its own `ge1:` ID.
4. **F5:** describe the unresolved-mentions report's actual format in SPARK.md (Spark JSON writer, `part-*.json.gz`, not canonical, not a contract table). Better: write it with canonical JSON lines (`Json.canonicalLine`) as `*.jsonl.gz` with record counts, still under `reports/`, so its marker entries carry counts. Choose and document.
5. **F6:** on every failure path before publication, remove `{graph root}/_work/run=<run>/` (best effort; log a failed removal). Document the failure residue and the recovery in SPARK.md §7.
6. **F7:** wait for the listener bus to drain before writing `stages.json` (for example, stop or flush the listener: `sparkContext.listenerBus` is private, so use a documented approach such as waiting for the last job's stages to be reported with a bounded wait), or state the limit in SPARK.md.
7. **F8:** fail the run (exit 1, nothing published) when any integrity-violation record fails the core validator. State the policy in SPARK.md §5.4.
8. **F9:** state in SPARK.md §5.2 that `teamSize` uses `MentionTeam.authorCount`, which equals `MentionAuthorship.authorCount` for each source work. Add a reader-level check that counts any disagreement as a violation (code `TEAM_SIZE_SOURCE_DISAGREEMENT`), and use the maximum `MentionAuthorship.authorCount` per §5.14 if they ever differ.
9. **F11, F12:** in SPARK.md, record the reproducibility limit (random part-file names, so markers differ between identical reruns while the content is identical) and the input schema versions accepted (1).
10. **F13:** `GraphRun` creates and stops its own session; it must not stop a session it did not create (use a fresh session, or record whether it was pre-existing). Add a test if cheap.

**Out of scope:** F4 (Parquet physical nullability versus §6.7) goes to domain-engineer later. F10 (marking `pe1:` and `ss1:` approved) is also deferred.

## Validation

- Run `sbt -batch "sparkAnalytics/scalafmt; sparkAnalytics/Test/scalafmt"`, then `sbt -batch "sparkAnalytics/test" > <scratchpad>/s1r-test.log 2>&1; echo "sbt exit=$?"` (at most 3 times).
- Rerun the real-data sample run into a **new** graph root `<scratchpad>/s1r-graph` with graph run `run1:5a1e3c00-0000-4000-8000-0000000000f2`, and report that the counts are unchanged.
- Check with `ps` that no other sbt JVM is running before each sbt command.
- **Report** the test names added and their results.
