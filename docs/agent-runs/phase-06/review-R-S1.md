# Review R-S1 (code-reviewer, 2026-11-21): REQUEST-CHANGES (covers S1, S0, C1C2R2)

Summary by the orchestrator. The reviewer's full report is in the session transcript.

**Verdict: REQUEST-CHANGES**, with 1 MAJOR finding against S1. S0 and C1C2R2 pass on their own (NITs only).

**Passed:**
- (a) D4-5 discovery: every check runs before a SparkSession exists, and every failure exits 1 with no output (tested).
- (b) Readers use the core codecs and validators in executors, with explicit schemas matching the core classes.
- (c) Job 1 logic: `IdentityStatus.classify`, every mention a node, `ResolvedWorkYear`, the title/venue rule, `ge1:` IDs and evidence per §5.16, the endpoint anti-join.
- (d) **No graph-sized data reaches the driver.** Every `collect`, `take`, `head` and `count` is bounded and commented.
- (e) Publication with the marker last; the manifest has the inputs, `parentRunIds` and data-derived window bounds.
- (f) SPARK.md partitioning and shuffle documentation.
- (h) The unresolved-mentions report is acceptable under D4-7: the facts are carried by `identityStatus` on contract records.
- (i) C1C2R2 is correct.
- S0 is sound.

**Findings:**
1. **MAJOR:** several S1 behaviours never fire in a test: `MENTION_WITHOUT_WORK` and `MENTION_WITHOUT_RESEARCHER` (only asserted to be 0), the exit on an invalid input line, the failing case of the policy-version check, and the title/venue fallback (the expectations were computed at run time).
2. **MINOR:** `Files.countLines` reimplements core `RunCompletion.countLines` and has a sign-extension bug (it fails closed).
3. **MINOR:** an `EDGE_ENDPOINT_MISSING` violation cites the dropped edge's own `ge1:` ID, which never resolves.
4. **MINOR (domain-engineer):** §6.7 says non-Option fields are "required", but Spark writes every Parquet column as nullable.
5. **MINOR:** the unresolved-mentions report format is misdescribed (Spark JSON, not canonical `*.jsonl.gz`).
6. **MINOR:** a failure after the session starts leaves `_work/run=…` behind, which blocks a rerun with the same ID. Undocumented.
7. to 13. **NITs:** `stages.json` written before the listener drains; violations rejected by the validator are only counted; the `teamSize` source; random part-file names (reproducibility); input schema versions not stated in SPARK.md; `getOrCreate` with stopping a caller's session; `pe1:`/`ss1:` still marked proposed (a human-gate wording item).

**Check failure (orchestrator):**
- `GraphRunSuite` "end to end" timed out after MUnit's default 30 s (35.5 s) in both the orchestrator's check (`<scratchpad>/p6/check-s1.log`, exit 1) and a concurrent Stop-hook check.
- Two full checks were running at once, but the test is too close to the limit, so this is treated as a defect.

**Routing (O5):**
- Findings 1-3, 5-9, 11-13 and the timeout go to work order S1R (spark-engineer).
- Finding 4 and NIT 10 are deferred to a later domain-engineer work order. They change nothing Spark writes today.
