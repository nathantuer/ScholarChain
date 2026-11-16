# Work order B2: hadoop-engineer, repair package B per review R1

**Owner:** hadoop-engineer. You are the only editing agent. **Wall-clock budget: 2 hours, hard.**
- Run `date` at start. Write progress checkpoints at about 45 and 90 minutes: append a short "done / in progress / not started" note to `modules/hadoop/HADOOP.md` under a temporary heading `## B2 progress (temporary)`, which you remove at the end. The orchestrator reads it.
- At 2 hours, **stop** and return `STATUS: FAILED` or `BLOCKED-ON` with what is done and what is not. Do not continue past the budget.

**Authority:**
- `docs/agent-runs/phase-04/review-R1-code-reviewer.md` (the findings, with file:line evidence);
- `decision-register.md` (P4-l sign-off; the MINOR-4 decision, below);
- `modules/core/CONTRACTS.md` (§5.3, §5.6, §5.7, §6.1, §6.2, §7.1);
- README Phase 4, job 1.

You write only `modules/hadoop/**`.

## Order of work (priority)

1. **MAJOR-1, scanner infinite loop.** `DblpRecordScanner.scala:155-161` with `:96` and `:105-120`.
   - Bound the whitespace scan in `endTagHere`, and make `fill` unable to spin when the buffer is full. A zero-length read must never be retried forever.
   - Treat an over-long end tag consistently with `maxRecordBytes` (for example as an oversize reject).
   - **Regression test** with more than 64 KiB of whitespace inside an end tag, run under a test timeout, so a regression fails instead of hanging.
2. **MAJOR-2, job 1 emits `SourceWorkAttributes`** (P4-l, approved; CONTRACTS §5.7):
   - one record per retained DBLP work;
   - written to `source-work-attributes` through `CuratedLayout`;
   - field rules exactly as approved:
     - `ee` links in source order, duplicates kept;
     - `venueText` = `journal`, otherwise `booktitle`;
     - `url`, `recordType`, `crossrefKey`, `publtype`;
     - `sourceModified` = `mdate` only when it is a valid `YYYY-MM-DD` calendar date.
   - Every emitted record must pass core's validator.
   - Tests: on fixture records, including record count equal to retained works, and determinism.
3. **MINOR-4, as decided by the human:**
   - **Invalid ORCID:** do not reject an otherwise valid publication. Keep it, leave the invalid ORCID out of the validated identifiers (`AuthorMention.orcid = None`), and emit an `UnsupportedIdentifier` (reason `INVALID_FOR_NAMESPACE`, §5.6) with provenance, through the existing layout record type.
   - **Malformed `mdate`:** keep the publication when the rest is valid. Leave `sourceModified` unset, and emit a structured diagnostic with provenance (source, snapshot, input URI, record locator, raw value). This is **not** an `UnsupportedIdentifier`. Use an existing hadoop-owned structured output (for example the reject-v1 format or a report), with a counter. Document it in `HADOOP.md`.
   - **If either decision needs a change to an approved core contract or schema, stop and return BLOCKED-ON with the exact proposed change.** Do not work around it.
   - Tests for both.
4. **MINOR-5:** tests for compressed DBLP input, a `.gz` fixture produced inside the test (no committed binary needed), through the local runner. The output must equal the uncompressed run.
5. **MINOR-1:** use core's public `PairConsolidation.mergeProvenance`; delete the copy in `Teams.scala`.
6. **MINOR-2:** rejects from jobs 2 and 3 carry a real `inputUri` and snapshot. Take `source` from the record, not a hard-coded DBLP.
7. **MINOR-3:** make the conflict-across-snapshots outcome consistent:
   - no work without its team, or a documented and counted policy that keeps outputs consistent;
   - document it in `HADOOP.md`;
   - test it with a fixture of two differing snapshots.
8. **MINOR-6 (G2-5(a)):** document in `HADOOP.md` the `rejects/`, `reports/` and `_work/` directories:
   - what each holds;
   - how they differ from curated outputs (not inputs to Spark; no `core` contract);
   - their retention and cleanup policy (who deletes, and when; no agent deletes data in S3, which is human-only).
9. **NITs:**
   - NIT-1: choose the reject reason structurally, not by the error message text;
   - NIT-2: delete the `probe` temp directory; use the common-name fixture in a test;
   - NIT-3: progress for compressed input, if cheap.
10. Update `HADOOP.md`: job 1's emitted fields, the removed "not representable" note, and the counters.

## Constraints

- Do not change stable-ID formulas, core contracts or existing v1 semantics. Core changes are BLOCKED-ON domain-engineer.
- Keep bounded resource use in tests. No large downloads, no network and no AWS.
- **File changes through the Edit or Write tools only**, not Bash or python.
- If the guard blocks a command, report it verbatim. Do not rephrase, split or script around it.
- Do not stage, commit or push. Use no destructive git command.

## Validate and report

- Run `sbt -batch check > <scratch log> 2>&1; echo "sbt exit=$?"` and report the exit code, the counts per module and the `markTestRun` hash.
- Report `git diff --stat` and the new files.
- Report the counters from a bounded local sample run, if time allows.
- Use the `docs/agents.md` §7 contract, with a table of each R1 finding: fixed, partly fixed, or not done, with test names.
