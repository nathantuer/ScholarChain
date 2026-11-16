# TE1 / TE1b (test-engineer): Phase 4 adversarial tests. Report (2026-11-15)

## TE1 (first run)

**FAILED (overrun), no work done.** First `date` 00:21:47 CST; the stop message reached the agent at 05:31:10 CST (about 5 h 09 min). It made about 14 read-only calls and wrote nothing. The cause is unknown. Human decision: rerun (decision register, "TE1 decision").

## TE1b (rerun)

**BLOCKED-ON hadoop-engineer.** About 24 of 120 min (10:47:15 to 11:11:20 CST).

**Files created**, all under `tests/`:
- `tests/src/test/scala/scholarchain/tests/hadoop/AdversarialSupport.scala`
- `AdversarialFixtures.scala`
- `HadoopAdversarialSuite.scala`

No other file was changed. No guard block.

**Deviation:** the agent has no Grep or Glob tool, so it used read-only `git ls-files` / `git grep`, and twice `grep` / `tail` on scratchpad logs.

**The run was not in the foreground.** The harness started it asynchronously (ledger correction). No stall occurred.

### Cases

The new suite has 18 tests: 16 pass and 2 fail. It uses 4 small pipeline runs (about 36.5 s) through the public `HadoopPipeline.run`.

| Case | Tests | Result |
|---|---|---|
| XML | records across 1 KiB splits each accepted or rejected exactly once, with exact counters and provenance on rejects; nested and unknown elements, DTD entities, BOM, CRLF, truncated file, unclosed, oversize, undefined entity | PASS |
| XML: CDATA in a title | `normalizedTitle` | **FAIL, D1** |
| XML: comment and PI in a title | `normalizedTitle` | **FAIL, D2** |
| Unicode | names and titles agree with core (NFC/NFD, combining marks, supplementary characters, zero-width and bidirectional controls, mixed scripts); §2.3-valid keys; full-width digits rejected | PASS |
| Missing fields | every OpenAlex/Crossref missing-field check rejects with its code and leaves no partial record; DBLP works without authors or year kept as documented | PASS |
| Duplicate IDs | DBLP and source duplicates and conflicts across files and snapshots; one ORCID iD across records and sources | PASS |
| Common name | refine (no block over max, identities, no self-pairs); chunk-sorted (documented chunks: 100 emitted, 200 not emitted, 300 implied); rerun determinism under both policies | PASS |
| Giant team | 40 authors: flagged, counted and kept, 780 pairs with provenance; pair counts 0/0/1/3/780 for teams of 0, 1, 2, 3 and 40 | PASS |
| Provenance | curated records carry run ID, snapshot and source record IDs | PASS |

### Defects found (tests left failing as evidence)

- **D1:** a DBLP title in CDATA is stored correctly ("Alpha & Beta Gamma"), but `normalizedTitle` = "cdata alpha beta gamma". Expected: "alpha beta gamma". Test at `HadoopAdversarialSuite.scala:152`.
- **D2:** a DBLP title containing a comment and a processing instruction is stored correctly ("Visible Words Here"), but `normalizedTitle` = "visible secret words words te1pi hidden here". Expected: "visible words here". Test at `:158`.
- **Likely cause** (inferred by the agent): `DblpRecordParser` builds `normalizedTitle` from the raw inner XML of `title` (`DblpRecordParser.scala:157, 254, 439`). Core's title rule strips only element tags. This contradicts HADOOP.md:192-194 ("removed and decoded exactly once").

### Checks

**Agent's check:** `sbt -batch check` exit 1 (533 s). core 384/384 and hadoop 244/244 passed. The tests project had 34 tests: 32 passed and 2 failed (D1, D2). The marker was not updated. The SubagentStop hook got the same result. Pre-test hash `a227fd4d…fc68336` over 312 files.

**Orchestrator check:** the orchestrator saw the same lines in `te1b-check.log` (Failed: Total 34, Failed 2; 533 s). Confirmed: no sbt or java process running, and the only change is the new directory under `tests/`.

### Routing

These are DBLP parser defects, so they go to hadoop-engineer (HX6, `work-order-HX6-hadoop-engineer.md`). This is a routine BLOCKED-ON routing (CLAUDE.md rule 3). If the fix turns out to need a core `title-norm-v1` change, that goes to domain-engineer and needs human sign-off.
