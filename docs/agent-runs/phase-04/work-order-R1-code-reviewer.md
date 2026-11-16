# Work order R1: code-reviewer, review C0, A4, A5 and package B (read-only)

**Owner:** code-reviewer. Read-only: write nothing. **Wall-clock budget: 45 minutes, hard.** At the budget, return a verdict on what you reviewed and list, explicitly, everything you did not review or could not verify.

No editing agent is running, and the test marker is current: the orchestrator's last `sbt -batch check` gave exit 0, hash `589807fb…70a0` over 239 files.

## Scope

| Package | What | Where to start |
|---|---|---|
| A4 | domain-engineer: review A repairs m1, m2, n3, n4, n5; `UnsupportedIdentifier` (P4-3) | `docs/agent-runs/phase-04/A4-report-and-verification.md`; `modules/core/**` (`normalize/TextNormalization.scala`, `ids/AbstractRefs.scala`, `model/UnsupportedIdentifier.scala`, `validation/Validation.scala`, the related suites) |
| A5 | build-engineer: hadoop SLF4J test binding, n1, n2 | `A5-report-and-verification.md`; `build.sbt`, `project/*.scala`, `modules/hadoop/src/test/resources/simplelogger.properties` |
| B | hadoop-engineer: DBLP job 1 (`dblp-extract`), job 6 (`mention-teams`, `mention-pairs`), pipeline, driver | `B-status-and-verification.md`, `work-order-B-hadoop-engineer.md`, `modules/hadoop/HADOOP.md`, every file under `modules/hadoop/src/**` |
| C0 | domain-engineer: G2-5(b) wording, §10.2 marking, the `SourceWorkAttributes` record, public `mergeProvenance` | `C0-report-and-verification.md`, `work-order-C0-domain-engineer.md`; the C0 files listed there |

A4, A5 and B are in commit `b58a0e9`. C0 is uncommitted on top of it.

**Authority:**
- README Phase 4 (lines 1107-1198);
- `decision-register.md`: P4-1 to P4-9, the G2 table, and the P4-l sign-off. P4-l was **approved by the human after C0**, so the "proposed" markers for it in CONTRACTS.md are expected and are not a finding;
- `modules/core/CONTRACTS.md`;
- `CLAUDE.md` and `docs/agents.md` (ownership, §3.4 responsibility split).

## Check

1. **Correctness:**
   - DBLP record boundaries and split handling;
   - pair expansion n(n−1)/2 and consolidation (§4.5);
   - counters and reject outputs;
   - determinism;
   - stable-ID use matching §3.5 (`sw1:`, `mp1:`, `am1:`, work IDs);
   - provenance on every record;
   - output layout §6.1 and §6.2.
2. **Contract fidelity:**
   - no approved formula, field or validator changed;
   - additive changes only;
   - G2-7b honoured (`WorkRecord` validator not tightened);
   - the `SourceWorkAttributes` validator matches §5.7 and the P4-l design.
3. **Real MapReduce (P4-7):**
   - real `org.apache.hadoop.mapreduce` mappers, reducers and partitioner;
   - no in-memory collection processing standing in for a job;
   - no mutable state shared across tasks.
4. **Ownership and boundaries:**
   - each path written by its owner;
   - `hadoop` depends only on `core`;
   - no score, threshold or decision in Hadoop code (P4-2);
   - the duplicated `mergeProvenance` in hadoop (it can now use core's).
5. **Tests:**
   - each behaviour change has tests that exercise it;
   - the tests assert the right thing;
   - gaps against the README Phase 4 gate (1, 2, 3 and larger author lists; adversarial XML; Unicode; missing fields; duplicate IDs; common names; giant teams).
6. **Security and hygiene:**
   - no secrets;
   - no network access in tests;
   - no copyrighted abstract text;
   - bounded resource use in tests.

## Report

- Verdict: APPROVE, REQUEST-CHANGES or BLOCKED-ON.
- Findings, each labelled **BLOCKER**, **MAJOR**, **MINOR** or **NIT**, with file:line evidence, the owner, and the package (A4, A5, B or C0).
- A section **"Not verified"**: everything you could not check, including anything that needs commands you cannot run (you have no Bash). Use the `docs/agents.md` §7 contract.



