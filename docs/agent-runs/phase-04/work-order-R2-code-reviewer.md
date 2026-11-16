# Work order R2: code-reviewer, re-review package B after the B2 repairs (read-only)

**Owner:** code-reviewer. Read-only: write nothing. **Wall-clock budget: 45 minutes, hard.** At the budget, return a verdict on what you reviewed and list what you did not review.

No editing agent is running. The test marker is current: the orchestrator's `sbt -batch check` gave exit 0, hash `b37875ef…f4dd` over 240 files, with hadoop at 44 tests.

## Inputs

- Your R1 findings: `docs/agent-runs/phase-04/review-R1-code-reviewer.md`.
- The repair order: `work-order-B2-hadoop-engineer.md`.
- The agent's report and the orchestrator's verification: `B2-report-and-verification.md`.
- The human's decisions: `decision-register.md`, "P4-l sign-off", and the MINOR-4 decision recorded in `progress-ledger.md`:
  - **Invalid ORCID:** the publication is kept, the invalid ORCID is left out of the validated identifiers, and an `UnsupportedIdentifier` is emitted with provenance.
  - **Malformed `mdate`:** the publication is kept, `sourceModified` is left unset, and a structured diagnostic is emitted (not an `UnsupportedIdentifier`).
  - Any change to an approved contract needs the human's approval first.
- The code: every file under `modules/hadoop/**`, including `HADOOP.md`, against `modules/core/CONTRACTS.md` §5.6, §5.7, §6.1, §6.2 and §7.1, and against README Phase 4.

## Check

1. Each R1 finding (MAJOR-1, MAJOR-2, MINOR-1 to MINOR-6, NIT-1 to NIT-3) is actually fixed, and its tests exercise the fix. For MAJOR-1, check that no path can still spin, including `fill`, look-ahead, the end tag and the root end.
2. MINOR-4 follows the human's decision exactly. No approved core contract, schema, stable-ID formula or v1 meaning changed, and nothing in core was edited.
3. New hadoop-owned behaviour is sound and documented:
   - `dblp-snapshot-conflict-v1`;
   - `field-diagnostic-v1` (`INVALID_ATTRIBUTE`, `EXTRA_URL`, `BLANK_ORCID`, `MALFORMED_MDATE`);
   - the `reject-v1` code changes;
   - attributes written through `_work` and re-keyed in job 2;
   - counters that still balance.
4. No regressions:
   - record boundaries;
   - pair counts;
   - determinism;
   - provenance;
   - real MapReduce;
   - no mutable shared state;
   - test resource bounds.
5. Anything new that R1 did not cover.

## Report

- Verdict: APPROVE, REQUEST-CHANGES or BLOCKED-ON.
- Findings labelled BLOCKER, MAJOR, MINOR or NIT, each with file:line, owner and package.
- A table of every R1 finding: verified fixed, partly fixed, not fixed, or not verified.
- A "Not verified" section.
- The `docs/agents.md` §7 contract.
