# C0 (domain-engineer): report and orchestrator verification (2026-11-08)

**Agent status:** COMPLETE. Dispatched 18:36 CST; the agent says it started 18:37 and its final `sbt check` finished 18:50; the harness reports about 14 minutes. That is inside the 90-minute budget, and the budget timer was stopped.

## Agent's changes (all under `modules/core/**`, uncommitted)

**New files:**
- `model/SourceWorkAttributes.scala`;
- `SourceWorkAttributesSuite.scala` (13 tests);
- frozen `contracts/v1/source-work-attributes.json`;
- 3 negatives (wrong `sw1:`, link with whitespace, empty record type).

**Modified files:**
- `CONTRACTS.md` (+226/−66 in total);
- `CuratedLayout.scala`: Scaladoc wording, new record type `source-work-attributes`, `RecordKeys.sourceWorkAttributes`;
- `Validation.scala`: a new validator only;
- `PairConsolidation.scala`: `mergeProvenance` made public, body unchanged;
- `field-sets.json`: one entry added;
- `Contracts.scala` and `ContractSuite.scala`: 26 → 27 contracts;
- `Phase4Samples.scala` and `PairSuite.scala`.

**What each task changed:**
- **G2-5(b), text only:** §5.1, §6.2, §8 and the `CuratedLayout` Scaladoc now state that S3 object keys may contain `:` and that colon-free segments are a ScholarChain interoperability convention.
- **G2 marking:** §10.2 P4-a to P4-k carry the human's decisions, with P4-e conditional (a open, b done), P4-g split (G2-7a approved, G2-7b rejected) and P4-k option C pending. The approved section headings are updated. `vectors-p4-proposed.json` is not renamed, because tests and documents reference that name.
- **P4-l:** `SourceWorkAttributes`, key `sw1:`, fields `recordType`, `links` (ordered list of strings), `url`, `venueText`, `crossrefKey`, `publtype`, `sourceModified` (ISO date), source provenance. Marked **"proposed, awaiting human sign-off"** at every mention (§5.3 row, §5.7, §6.1, §6.2, §7.1, §9, §10.2, §11.7). There is no new or changed stable-ID formula and no `vn1:dblp` rule; X2 stays deferred.

## Guard block (reported by the agent)

- A Bash `python3` edit to `CONTRACTS.md` §10.2 was blocked: "Bash command could write, move, or delete .claude/.last-test-run". The command text contained Markdown such as `(G2-5).**`, the documented **B10** over-block.
- The agent did not retry in Bash. It made the edit with the Edit tool, the workaround documented for B10 in `docs/agents.md` §8.
- **Orchestrator note:** the agent also edited `Contracts.scala` and `CuratedLayout.scala` through Bash and `python`, inside its own paths. That skipped the formatter hook, and its first `sbt check` failed on format (exit 1). It fixed this with `core/scalafmtAll`.

## Orchestrator verification

- **Scope:** `git status` shows changes only in `modules/core/**`, plus my own `docs/agent-runs` files.
  - `git diff --quiet -- modules/core/src/test/resources/stable-ids` succeeds: the ID vectors are unchanged.
  - The diff of `model/Records.scala` (`WorkRecord`) and `ids/` is empty.
  - The `Validation.scala` diff removes no lines.
  - `field-sets.json` only adds the new entry.
  - The removed lines elsewhere are Scaladoc and the `private[model]` modifier.
- **P4-l:** every `CONTRACTS.md` occurrence says proposed or not decided; none says approved.
- **§8.2:** `sbt -batch check > scratchpad/check-C0-orch.log 2>&1; echo "sbt exit=$?"` gave **`sbt exit=0`**.
  - core `Passed: Total 328` (was 312), hadoop 29, tests 16, Python 275.
  - `markTestRun: wrote .claude/.last-test-run (inputs-sha256=589807fbad885f77a7ddab04748112dc2361250953c602b804afeabfc0e570a0 over 239 relevant files)`, equal to the agent's value.
- **Not yet done:** code-reviewer review of C0, and of A4, A5 and B.

## Open for the human

- Sign off or reject P4-l.
- Note the agent's assumptions:
  - `links` is a plain string list with duplicates kept;
  - `venueText` is `journal`, or `booktitle` when there is no `journal`;
  - `sourceModified` is limited to `YYYY-MM-DD`.
- Decide whether the next step is a code review of C0.
