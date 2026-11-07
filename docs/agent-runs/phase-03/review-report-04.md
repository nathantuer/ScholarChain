# Review report 04: code-reviewer, Phase 3 dispatch 14 (as returned, condensed)

Read-only; no commands run by the reviewer; relies on `verification-integrated-04.md` (whose suite counts add up to its totals).

**Scope A (the D11 repair, domain-engineer): APPROVE**, with LOW and NIT follow-ups. No HIGH or MEDIUM findings.
**Scope B (the orchestrator's acceptance records): not accurate.** One MEDIUM, three LOW and five NIT, all fixes to the records, not gate failures. The corrections are recorded in `review-report-04-corrections.md`.

## Scope A

1. **R3-L1 is fixed.** `match-decision.json:6-8,32-37` use `dblpPersonNameExact`, `exact-dblp-person-name` and `DBLP_PERSON_NAME_EXACT`, and its provenance cites `am1:…ea0889` and `src1:dblp:homepages/00/0001` (`:16-19`). `author-mention.json:12-16` and `canonical-researcher.json:28-32` cite the src1 reference too. The old example is the negative `negative/match-decision-pid-equality-without-pid.json`, failing with exactly 3 errors and their full messages (`ContractSuite.scala:114-133`). `negative/confidence-out-of-range.json` carries only the confidence defect (`:182`). The chain test (`:74-110`) checks that the linked PID, `dblpPidOfPersonRecord(ref)`, the sr1 recomputation and the decision's inputs agree.
2. **Derivation from cited inputs:** the feature, rule and reason code follow from the mention's rawName (`Samples.scala:98`) and the cited person record, under the rule in `datasets/schemas/dblp.md:40` ("The link is the exact name string"), which CONTRACTS.md:242-245 quotes correctly. The names are labelled illustrative (CONTRACTS.md:249-253; `Samples.scala:271-278`). Dropping `nameSimilarity` was correct.
3. **Source assertions:** the fixtures are labelled synthetic; no real DBLP record or match is claimed. The design does rest on DBLP structural claims without evidence records (A-L3).
4. **`src1:` is sound:** the body is the §2.1 DBLP normal form, re-validated by renormalizing (`StableIds.scala:586`); `dblpPersonRecord` rejects a non-normalized PID (`:246-252`); `dblpPidOfPersonRecord` requires `homepages/` and a PID of at least 2 segments (`:258-267`), so the round trip is the identity; `src` cannot collide with `sr` (`:543`; `StableIdSuite.scala:563-565`); it is unhashed, so no vector is needed. No regression found; the wider acceptance is documented (CONTRACTS.md:727-729).
5. **The new rule can fail** (`ValidationSuite.scala:462-508`). It is both too narrow and too broad (A-L2).
6. **No stable ID or field set changed** (md1 `277e13c6…764c4a`, am1 `e5dcb26d…ea0889`, sr1 `acd8a317…62284d8f`; field keys unchanged). Not independently verified: that `field-sets.json` and `vectors-v1.json` are byte-unchanged, and that the negative is a byte-identical copy (no git baseline exists for untracked files); the passing suites cover this.

Findings:
- **A-L1 (LOW, domain-engineer):** the §3.6 citation rule (CONTRACTS.md:238-241, "cites the person record", "must yield the PID the record carries") is normative but not validated (§7 at :481-484; `Validation.scala:563-614`). A linked mention citing `src1:dblp:homepages/99/9999` while carrying `dblp-pid 00/0001`, or a name-exact decision citing only the am1, both pass. Fix: document it as a fixture-checked convention, or validate that a SCHOLARCHAIN record carrying a `dblp-pid` cites a `src1:` that yields it.
- **A-L2 (LOW, domain-engineer; human decision under §10 item 11):** the token rule is too narrow (`dblp-person-id`, `pidEqual` and `authorPidMatch` pass; `ValidationSuite.scala:468`) and too broad (it matches any token containing `dblppid`, so a REJECTED or UNRESOLVED decision with `DBLP_PID_ABSENT` is rejected, `Validation.scala:554-555`; and it fires for either am1 version, so a later decision comparing an already-linked mention's PID is rejected). Documented at CONTRACTS.md:501-511 and :655-656.
- **A-L3 (LOW, dataset-engineer for evidence; human for H1):** `DblpPersonKeyPrefix = "homepages/"` (`StableIds.scala:240`) and the §7 premise rest on `dblp.md:38-40` without an evidence record. If dblp.dtd gives `author` a PID attribute, the rule rejects legitimate decisions and question 10 changes.
- **A-N1 (NIT, domain-engineer):** `match-decision.json:26-29` lists an OPENALEX upstream snapshot although both inputs are DBLP (same class as R3-N2).
- **A-N2 (NIT, domain-engineer):** the person record's name appears only in prose, and `canonical-researcher.json:18` nameVariant "A. Sample" is not derivable from any fixture.

## Scope B

- **B-M1 (MEDIUM):** human-gate.md extended the human's D1 "agreed in principle" to §10 item 11 (`src1:`), which did not exist when the human gave D1 (prompt-final-repair.md:9). summary.md likewise. Fix: mark item 11 (src1, the citation rule and the §7 PID rule) as a new, outstanding sign-off not covered by D1.
- **B-L1 (LOW):** summary.md and human-gate.md recorded review 04 as done, and listed `review-report-04.md`, before it existed.
- **B-L2 (LOW):** the worksheet called the evidence records "committed"; they are untracked.
- **B-L3 (LOW):** worksheet row 7 and F8 omit two DBLP claims the repair relies on: the `homepages/<pid>` person-key convention and the exact-name link rule (`dblp.md:39-40`).
- **B-N1:** the seven URLs come from review-report-02.md:33, not from human-gate.md, which no longer lists them.
- **B-N2:** row 5d's evidence is a `<meta property="dc:title">` tag, not visible text.
- **B-N3:** F7 gives R3-N7 to test-engineer only (the review says test-engineer or dataset-engineer); F7 drops the manifest `:597` reference for R3-N8; F3's "or vendor it" goes beyond D4's wording.
- **B-N4:** "All fixed or deferred to the human" (human-gate.md) versus "all fixed" (summary.md) for review 01.
- **B-N5:** the docs file count in verification 04 is point-in-time (31 then, 33 now); consistent.

Accurate: every worksheet assertion and excerpt matches its evidence record (all 21 checked); the release-date conflicts are flagged correctly; D2-D10 and D12 are quoted verbatim and marked ◐; there is no signature, acceptance claim or human-verified claim; F1-F7 cover R3-N1 to N9 and D2-D5, D9 and D10; the numbers are consistent (174 + 16 = 190, 215, the hash, 145 files, 61 dataset files, 58 core files).

## Gate

Once B-M1 and B-L1 are corrected, the README Phase 3 gate is blocked only by the human: the H1 spot-check, the D1 check of the complete contract, the new §10 item 11 sign-off, and review 03 question 10 (plus the A-L2 breadth). No agent-side repair blocks the gate.
