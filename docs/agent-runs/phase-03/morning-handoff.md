# Phase 3 morning handoff (2026-11-06)

## A. Executive summary

**Phase 3 is technically ready for human acceptance. It is not accepted.**

- All agent work is complete.
- The orchestrator's final verification passes: 193 Scala tests, 238 Python tests and manifest validation, all exit 0.
- The final independent review is **APPROVE with no blockers**.
- What remains is yours:
  - confirm the transcription of your source checks;
  - make five open decisions (D1a, D13, Q10, X1-X3, and the D1 contract check);
  - confirm D2-D12;
  - sign §7 of `human-gate.md`;
  - commit and push.

Nothing is staged, committed or pushed.

Since your evidence of 2026-11-06:
1. **Reconciled your evidence.** `h1-spot-check-worksheet.md` labels every source H (you inspected it), A (agent evidence), or both.
2. **Impact assessment.** Independent and read-only: `audit-report-05.md`.
3. **Repair round 4.** Two parallel agents stalled for about 7 hours before you interrupted them. The approved sequential recovery then completed their work.
4. **Verification.** Mine, run twice.
5. **Final independent review.**
6. **These documents.**

## B. The DBLP discovery

**What the evidence says:**
- **The bulk DTD** (`dblp.dtd`, dated 2023-05-10) declares the `author` attributes `aux`, `bibtex`, `orcid`, `label` and `type`, and **no `pid`**.
- **The person-page export** (`dblp.org/pid/00/1.xml`) **does** carry `author pid="00/1"`, including inside publication records, and a person record keyed `homepages/00/1`.
- **Your interpretation:** a shared name is not proof of identity, and suffixes or alternate names must not be stripped or treated as equal.

**What was wrong:** the contract text, the dataset notes and the D11 example made two universal claims:
- that a DBLP mention never carries a PID;
- that the exact name string *is* the identity link.

**What changed (no implementation defect; no stable ID changed):**
- **Bulk scoping.** Every "no PID" statement now applies only to the supported **bulk XML**. The person-page export is named as a PID-bearing format that is **out of scope** (deferred item X1). No parser for it was added.
- **Candidate name evidence.** Exact-name equality is now **candidate name evidence**: not PID evidence, and not identity by itself. Whether it suffices to accept a match is Phase 5 policy.
- **Two kinds of PID.** A **source-supplied** PID (under the source's provenance) is distinguished from one **attached by entity resolution** (under ScholarChain provenance). The second must now cite its `md1:` match decision and a `src1:dblp:homepages/<pid>` record that yields the same PID. This is a new validation rule with tests.
- **Validator message.** The §7 message no longer tells producers to link by exact name.
- **D11 example.** It is labelled an illustrative placeholder. Its ACCEPTED/0.98 outcome is your decision D13.
- **Unsourced name variant.** "A. Sample" was removed.
- **Parser test.** A bulk `author/@pid`, if one ever appears, is never emitted as a PID.

## C. Changes made in this session (2026-11-06)

| File | Owner | Why |
|---|---|---|
| `modules/core/CONTRACTS.md` | domain-engineer | §3.6, §5, §7 and §10 rescoped; new §10.1 (X1-X3) and §11.4 (change log) |
| `modules/core/src/main/scala/…/validation/Validation.scala` | domain-engineer | new `attachedPidCitationErrors`; rewritten §7 message |
| `modules/core/src/main/scala/…/model/Records.scala` | domain-engineer | documents source-supplied versus entity-resolution-attached PIDs |
| `modules/core/src/test/scala/…/{Samples,ContractSuite,ValidationSuite}.scala` | domain-engineer | placeholder label, pinned messages, citation-rule tests (ValidationSuite was reformatted after the interruption) |
| `modules/core/src/test/resources/contracts/v1/canonical-researcher.json` | domain-engineer | `nameVariants` without "A. Sample" (the only frozen value changed) |
| `datasets/schemas/dblp.md` | dataset-engineer | bulk-XML scoping; the person-page export out of scope; candidate name evidence |
| `datasets/dataset-manifest.yaml` | dataset-engineer | DBLP and Crossref wording; the DTD's own date; 11 `human_inspected` annotations |
| `datasets/scripts/validate_manifest.py` | dataset-engineer | accepts `human_inspected` on verified facts only, and checks it against the worksheet |
| `datasets/tests/{test_manifest,test_samples}.py` | dataset-engineer | updated DBLP-note assertions; 21 `human_inspected` tests; the bulk `author/@pid` test |
| `datasets/evidence/dblp/dtd-{author-attributes,own-date,person-key}.json`, `datasets/evidence/crossref/rest-api-{no-sign-up,json}.json` | dataset-engineer | agent evidence for pages you inspected. The person-page export answered HTTP 202 (bot challenge) and was not worked around |
| `docs/agent-runs/phase-03/*` | orchestrator | `prompt-final-audit.md`, `audit-report-05.md`, `repair-work-order-round4.md`, `verification-integrated-05.md`/`-06.md`, `review-report-06.md`, worksheet, human gate, summary, this file, dispatch log |

**Removed:** three `.pyc` files, created by my own `py_compile` syntax check at 11:06:01, which you authorized me to remove. Only those exact files, plus their two emptied `__pycache__` directories (removed with `rmdir`).

## D. Verification (`verification-integrated-06.md`; run by me, with no agent running)

| Command | Exit | Result |
|---|---|---|
| `python3 -B datasets/scripts/validate_manifest.py` | 0 | `manifest OK` (4 selected, 5 candidates); evidence 26/26 referenced; 11 human-inspected facts |
| `python3 -B -m unittest discover -s datasets/tests -v` | 0 | **238 run, 238 passed**, 0 failed, 0 skipped |
| `sbt -batch check` | 0 | core **177/177** (Config 18, Contract 39, Validation 30, Json 14, Pair 17, StableId 33, StableIdVector 26); cross-module **16/16**; `inputs-sha256=84582a9431143e6f086c373db3599472e65ec7cb6b8f017d052dece679faf4b3` over 150 files |

Total: **431 tests passed, 0 failed.** The 238 Python tests are not yet part of `sbt check` (F3).

## E. Independent review (`review-report-06.md`)

**APPROVE, no blockers.**
- All audit-05 findings are closed.
- No fabricated identity evidence.
- Stable IDs are consistent and unchanged.
- `human_inspected` is applied only to facts you inspected.
- Optional items:
  - O1 (`.pyc` files) and O3 (worksheet text): since fixed.
  - O2: the validator reads the worksheet, so commit the worksheet with `datasets/**` and keep its row IDs and status prefixes.
  - O4-O8: minor wording and Phase 4/5 notes (`human-gate.md` F10, F9).
- **Caveat:** the claim that round 4 left the other fixtures byte-identical rests on an agent comparison against earlier build copies, because there is no git baseline. The vectors and pinned IDs, which `sbt check` tests, support it.

## F. Your remaining decisions (`human-gate.md` §4)

1. **H1:** confirm that `h1-spot-check-worksheet.md` matches what you saw. Optional: inspect B1 (OpenAlex LICENSE.txt) and B2 (Crossref license table), which are agent-only.
2. **D1:** check the complete contract, `modules/core/CONTRACTS.md`.
3. **D1a:** sign off §10 items 2, 8 and 11 as written now (`src1:`, the enforced citation rule, the rescoped §7 rule), and decide the §7 rule's breadth.
4. **D13:** keep the D11 example ACCEPTED/0.98 as a labelled placeholder (recommended for Phase 3), or change it to UNRESOLVED (which would change sr1 and cascade into other IDs).
5. **Q10:** a universal rule rejecting a DBLP-provenance mention that carries a PID? Recommended: **no**, because PID-bearing formats exist and provenance does not record the format.
6. **X1-X3:** accept as deferred.
7. **D2-D12:** confirm the decisions you agreed in principle.
8. **§7:** sign the acceptance statement.

## G. Git status (HEAD `7207c1e`; nothing staged)

```
 M build.sbt
 M project/Versions.scala
?? datasets/   (66 files)
?? docs/agent-runs/phase-03/   (orchestrator records)
?? modules/core/   (58 files: CONTRACTS.md, main and test sources, fixtures, vectors)
?? tests/src/test/scala/scholarchain/   (4 files)
```

No `__pycache__`, `.pyc` or approval file is present.

## H. Recommended next step

1. Read this file, then `human-gate.md` §4, then `h1-spot-check-worksheet.md`.
2. Decide H1, D1, D1a, D13, Q10 and X1-X3, and confirm D2-D12. If you want any change, tell the orchestrator and it will route it.
3. Optional: rerun the three commands in §D from your own terminal.
4. Fill in `human-gate.md` §7.
5. Stage the build files, `datasets/`, `modules/core/`, `tests/src/` and `docs/agent-runs/phase-03/` together. Check that nothing else is staged (no `.claude/.last-test-run`, `.env*` or `__pycache__`). Commit, then push.
6. Record the commit hash in `commit.txt` in a follow-up.

**No files were staged, committed, or pushed. Phase 3 final acceptance remains with the human operator.**
