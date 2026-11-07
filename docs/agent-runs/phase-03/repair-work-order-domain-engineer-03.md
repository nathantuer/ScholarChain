# Repair work order: domain-engineer, Phase 3 dispatch 13 (D11, review 03 R3-L1)

**Owner:** domain-engineer. **Scope:** `modules/core/**` only. **Human direction (2026-11-05, agreed in principle):** "D11: FIX NOW before Phase 3 acceptance. The frozen match-decision.json claims DBLP PID equality without supporting mention PID or provenance. … correct the fixture and any needed tests or validation without inventing a source assertion."

Read first: `docs/agent-runs/phase-03/review-report-03.md` (R3-L1, and R3-N1/N2 for context only), `modules/core/CONTRACTS.md` §2.1, §3.5, §3.6 and §5.1, and the current `contracts/v1/{match-decision,author-mention,canonical-researcher,work-record}.json` with `Samples.scala`.

## The defect

`contracts/v1/match-decision.json:6-9,32-36` (`Samples.scala:265-280`) records `dblpPidEqual: 1`, a rule `exact-dblp-pid` and the reason code `DBLP_PID_MATCH` for a `sourceId` mention (am1) that carries no PID (`work-record.json:48`, `sourceAuthorIds: []`). Its provenance cites only that mention. CONTRACTS.md §3.6 says a PID reaches a mention only through an entity-resolution link from a DBLP person record (`homepages/<pid>`), and no provenance in any fixture cites that person record. The example therefore asserts a feature and a rule that its own cited inputs cannot support.

## Required result

1. **The match decision example asserts only what its cited inputs support.**
   - Every feature, rule and reason code must be derivable from records cited in its provenance.
   - For a mention without a PID, a DBLP-PID equality feature or rule is not allowed. Replace it with the evidence the §3.6 rule actually uses: the exact name string, including any disambiguation suffix, of the mention matched against a DBLP person record. Use whatever feature, rule and reason-code names fit the documented policy, and document them as illustrative of the Phase 5 policy, not as the policy itself.
2. **The DBLP person record behind PID `00/0001` is cited.**
   - Decide, document in CONTRACTS.md, and apply one way for ScholarChain-derived records (match decision, linked author mention, canonical researcher) to cite a DBLP person record.
   - Use the existing §2.1 normalized DBLP record-key form (for example `homepages/00/0001`) where provenance rules allow it, or another existing documented mechanism. Do not invent a new ID kind unless you must; if you must, version it and add it to the §10 sign-off list.
   - The cited key must be consistent with the PID it yields (`homepages/00/0001` gives `00/0001`).
3. **The fixtures stay synthetic and are labelled as such.** Keep the placeholder identifiers used today (`00/0001`, example DOIs, Josiah Carberry). Do not claim that any real DBLP person record or real-world match exists.
4. **Validation.** Add a validation rule, or a documented, tested pure check, so that the chain cannot be broken silently:
   - a MatchDecision whose features or rules assert DBLP-PID equality must cite inputs that carry a PID on both sides;
   - and/or a DBLP-provenance AuthorMention carrying a `dblp-pid` is rejected, because only a SCHOLARCHAIN entity-resolution record may carry one.

   Choose the smallest rule set that makes the R3-L1 example fail validation in its old form, and pass in its corrected form. Add it to the documented rules. If you judge one of these rules too strong for Phase 3, say why and leave it for the human.
5. **Tests.** Keep the old defective example as a negative fixture (`negative/…`), rejected with the expected message. The corrected example passes all three frozen checks. A test asserts that the linked mention's PID, the person record key cited in provenance, and the match decision's inputs agree.
6. **Change log.** Record every changed frozen value (including any am1, md1, au1, sr1 or researcher ID change) in CONTRACTS.md §11 (a new §11.3) and in the §10 sign-off list if a formula or rule changed. Keep the "proposed, awaiting human sign-off" marking.

## Out of scope

R3-N1 to N9 (deferred to Phase 4 by the human, D12), any other change, and any file outside `modules/core/**`. If the repair would need a change outside core (for example in `datasets/**` or the shared contract), stop and return BLOCKED-ON orchestrator.

## Verification

`sbt -batch core/scalafmtAll`, then `sbt -batch check`. No other agent is running sbt. Paste the exit code, per-suite counts and totals (run, passed, failed, skipped), and the `markTestRun` line. Do not stage, commit or push. Report with the `docs/agents.md` §7 contract, plus: the before and after excerpt of the match-decision example, every changed frozen value, the new validation rule or rules with their messages, and the sign-off items affected.
