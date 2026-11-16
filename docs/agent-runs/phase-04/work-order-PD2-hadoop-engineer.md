# Work order PD2: hadoop-engineer, R8 cleanups and README job 5 (candidate feature construction, `MatchCandidate`)

**Authorized by the human 2026-11-11** ("Continue making progress toward completing Phase 4 using the existing approved contracts"). Owner: hadoop-engineer. Only editing agent. **Wall-clock budget: 180 minutes, hard.** Run `date` at start and after every 3-4 edits; stop immediately when over budget and return FAILED or BLOCKED-ON with the item table.

File changes only with the Edit or Write tools (no scripted edits). Write only `modules/hadoop/**`. Preserve all uncommitted work (no `git checkout`, `restore`, `stash`, `reset`). No core, contract, schema or stable-ID change: if one is needed, stop that item, report BLOCKED-ON domain-engineer with the exact change, and continue with the rest.

**Authority:**
- README Phase 4 job 5 ("Join records within blocks. Compute deterministic match features. Emit MatchCandidate records rather than final guesses hidden inside logs.") and "Required operational behavior" (counters, partition strategy, compression, determinism, idempotent run-scoped paths).
- P4-2: Hadoop emits deterministic **preliminary** features only; no score, confidence, threshold or decision.
- CONTRACTS.md §1 (`MatchCandidateKind`), §3.5 (`mc1:` formula, `StableIds.matchCandidate`), §4 (canonical order), §5.3 (`MatchCandidate` row and the paragraph after it: the Hadoop stage owns feature names and the feature-set vocabulary), §5.6 if relevant, §7.1 (validation, the decision-word rule), §8.1.
- `review-R8-code-reviewer.md`; PD1's job 4 output (`_work/…/candidate-blocking/blocks/`, `candidate-block-v1`) and `HADOOP.md` "Job 4".

## Items, in order

0. **R8 cleanups (job 4 and job 2):**
   - MINOR-1: stream rejects in the job 4 reducer (no `.toVector.sorted` over a whole input's rejects); keep the memory bound documented;
   - MINOR-2: test the job 4 `SCHEMA_FAILURE` reject path (an invalid curated line, and a valid line whose source work ID does not resolve);
   - MINOR-3: cap the `oversizeBlocks` list held by the driver, written to `counters.json` and printed (like `largestBlocks`), with a pointer to the report directory; test;
   - MINOR-5: a test that fails if either job stops applying `FieldDiagnostic.boundedMessage`;
   - NIT-2 (an empty `locations` list: the `primary_location` exclusion reason must be true, or the URLs must be reported), NIT-3 (stale docs), NIT-4 (make the pipeline-test recomputation select keys independently, or document the limitation).

   Leave R8-MINOR-4 (fallback keys), MINOR-6 (core example config) and NIT-1 (`grants` with `funders` only) unchanged: they are with the human or another owner.
1. **Design note first.** Before coding job 5, add a short `HADOOP.md` section for README job 5 covering:
   - inputs (job 4 blocks plus the curated mentions, works and teams the features need) and how records are joined within blocks without unbounded reducer memory;
   - candidate kinds emitted: `MENTION_MENTION` and `WORK_WORK`. `MENTION_PERSON_RECORD` only if DBLP person records already exist as a curated output; otherwise document it as deferred (no new record type);
   - **de-duplication across blocks**: one `MatchCandidate` per (kind, left, right, featureSetVersion), with `blockKeys` the sorted, distinct union of the blocks that produced the pair; how this is done without loading all pairs of a block key into memory;
   - the feature set: a versioned name (Hadoop-owned, for example `hadoop-preliminary-features-v1`), each feature's exact definition, range and its handling of missing inputs (a feature that cannot be computed is omitted, never NaN or infinite; the map must stay non-empty). Use core normalization functions; do not reimplement shared normalization (if one is missing, BLOCKED-ON domain-engineer). Features must be deterministic and must not be scores (no weighted sums, no thresholds, no decision words, §7.1);
   - the output: the curated `match-candidates` dataset at the §5.6 / curated-layout path for this run, validated with the core `MatchCandidate` validator before write, plus rejects and reports;
   - the mapper and reducer key-value contracts, partitioning, compression, and counters.
2. **Implement README job 5** as a real `org.apache.hadoop.mapreduce` job (or a chain of jobs) following the design note:
   - deterministic output, no mutable shared state;
   - `candidateId` from `StableIds.matchCandidate`; canonical side order for symmetric kinds;
   - counters: input, candidates emitted per kind, duplicate pairs merged across blocks, missing-key, schema failures, features omitted per feature name, plus the README-required names; the pair total must reconcile with job 4's `CANDIDATE_PAIRS_EMITTED` (before de-duplication).
3. **Tests:**
   - unit tests for each feature (including missing inputs, Unicode, and the bounds);
   - candidate ID stability (the same pair from two different blocks gives one record with both block keys);
   - every written record passes the core `MatchCandidate` validator, including the decision-word rule;
   - a pipeline test on the Phase 4 fixtures (common name, giant team, OpenAlex, Crossref) asserting counts, reconciliation with job 4, and determinism (two runs, byte-identical).
4. **Wire it into `HadoopPipeline`** and `LocalSampleRun`. Keep pipeline-test runtime small.

## Constraints

- No network, AWS or large downloads; no whole-disk `find`; leave no background process.
- No stage, commit or push.
- Report guard blocks verbatim; do not retry a blocked command in any reworded or narrowed form. Keep Markdown, `.*` regexes and the test-marker path out of Bash command text. macOS has no `timeout` command.

## Validate and report

- `sbt -batch check > <scratchpad log> 2>&1; echo "sbt exit=$?"`: exit code, per-module counts, `markTestRun` hash.
- `LocalSampleRun` counters for jobs 4 and 5 (two runs, showing determinism); candidates per kind; the feature-omission counts; the reconciliation with job 4.
- An item table with test names; files created and modified; the `docs/agents.md` §7 contract.
