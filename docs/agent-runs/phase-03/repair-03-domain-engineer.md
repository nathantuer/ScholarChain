# Repair 03: domain-engineer, Phase 3 dispatch 13, D11 (as returned, condensed; verified in `verification-integrated-04.md`)

STATUS: COMPLETE. OWNER: domain-engineer. WORK ORDER: `repair-work-order-domain-engineer-03.md` (D11, review 03 R3-L1).

## Change

`contracts/v1/match-decision.json`, before:

```text
"features": { "dblpPidEqual": 1, "nameSimilarity": 0.97 },
"provenance": { ... "sourceRecordIds": ["am1:e5dcb26d…ea0889"] ... },
"reasonCodes": ["DBLP_PID_MATCH"],
"rulesFired": ["exact-dblp-pid"],
```

After:

```text
"features": { "dblpPersonNameExact": 1 },
"provenance": { ... "sourceRecordIds": ["am1:e5dcb26d…ea0889", "src1:dblp:homepages/00/0001"] ... },
"reasonCodes": ["DBLP_PERSON_NAME_EXACT"],
"rulesFired": ["exact-dblp-person-name"],
```

The feature, rule and reason names are documented as illustrative of the Phase 5 policy, not as the policy. The person record and the match are labelled synthetic. `nameSimilarity` (0.97) was dropped because it contradicts an exact match; confidence stays 0.98 (illustrative).

## Mechanism: a new ID kind `src1:` (CONTRACTS.md §10 item 11, needs sign-off)

SCHOLARCHAIN provenance accepts only stable IDs (§2.1), so the bare key `homepages/00/0001` is rejected there (a test pins this). No existing kind names a DBLP person record: `w1:dblp:` would mislabel it as a work, and `ds1:` names a snapshot. New: `src1:dblp:<§2.1 DBLP record key>`, versioned, not hashed, namespace `dblp` only. Helpers: `StableIds.sourceRecord`, `StableIds.dblpPersonRecord(pid)` (gives `src1:dblp:homepages/<pid>`), and `StableIds.dblpPidOfPersonRecord(ref)` (gives the PID back; rejects anything not under `homepages/`).

## New validation rule (CONTRACTS.md §7)

When the MatchDecision source or target is an `am1:` mention, no feature key, rule or reason code may assert DBLP-PID equality. A token does so when its letters and digits, lower-cased with Locale.ROOT, contain `dblppid` (`Validators.assertsDblpPidEquality`). Message: `'<token>' asserts DBLP-PID equality, but '<am1 ID>' is an author mention, which carries no DBLP PID before entity resolution (CONTRACTS.md section 3.6); link a mention to a DBLP person record by its exact name string and cite the record (src1:dblp:homepages/<pid>)`. It does not apply between two researchers. **Not implemented, left for the human (review 03 question 10):** rejecting a DBLP-provenance AuthorMention that carries a `dblp-pid`. It is not needed for R3-L1, and could be too strong if DBLP exports ever carry PIDs on author elements (unverified; worksheet row 7).

## Frozen values

- `match-decision.json`: features, rulesFired, reasonCodes and provenance `sourceRecordIds`, as above.
- `author-mention.json` and `canonical-researcher.json`: provenance `sourceRecordIds` gain `src1:dblp:homepages/00/0001`.
- `negative/confidence-out-of-range.json`: rebuilt from the corrected decision with confidence 1.5.
- New `negative/match-decision-pid-equality-without-pid.json`: a byte-identical copy of the old example, rejected with exactly 3 errors (`$.features.dblpPidEqual`, `$.rulesFired[0]`, `$.reasonCodes[0]`).
- **No stable ID changed** (md1 `277e13c6…764c4a`, am1 `e5dcb26d…ea0889`, sr1 `acd8a317…62284d8f`, au1 and all others). `field-sets.json` and `vectors-v1.json` are unchanged.

## Files

Created: `negative/match-decision-pid-equality-without-pid.json`. Modified: `StableIds.scala`, `Validation.scala`, `Samples.scala`, `ContractSuite.scala`, `ValidationSuite.scala`, `StableIdSuite.scala`, `JsonSuite.scala` (two map-rendering tests now use neutral keys), the three fixtures above, `negative/confidence-out-of-range.json`, and `CONTRACTS.md` (§2.1, §3.5, §3.6, §5.1, §7, §9, §10 item 11, new §11.3).

## Tests (as reported)

`sbt -batch check` exit 0: core 174 (+5 tests), tests 16, total 190 passed. `inputs-sha256=f7f5a31d…35ce` over 145 files. A chain test checks that the linked mention's PID, `dblpPidOfPersonRecord(src1:dblp:homepages/00/0001)`, the researcher anchor and its sr1 recomputation, and the decision's cited inputs all agree. The corrected example passes all three frozen checks.

## Guard blocks (as reported, not retried)

A `sbt … | grep -E "…|==> X" | head` pipeline was blocked (B3). A Python heredoc edit of `StableIds.scala` was blocked ("references a secret path"); the Edit tool was used instead.

## Risks (as reported)

`src1:` is accepted wherever any stable ID is accepted (graph-edge source evidence, match-decision endpoints). The `dblppid` token rule depends on vocabulary. The canonical researcher's nameVariants "A. Sample" is not derivable from any cited fixture (outside R3-L1; unchanged). R3-N1 and R3-N2 remain (D12). Entity resolution must cite person records as `src1:`.

## Human items

Sign off §10 item 11 (`src1:`, its PID round trip, the §3.6 citation rule, the §7 PID-equality rule); re-check items 2 and 8; decide review question 10.
