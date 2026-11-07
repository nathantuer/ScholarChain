# Audit report 05: DBLP identity impact assessment (code-reviewer, Phase 3 dispatch 16, 2026-11-06; as returned, condensed)

Read-only; no commands run. Input: the human's observations in `prompt-final-audit.md` §3-§4.
- (A) The bulk DTD (dated 2023-05-10) declares author attributes `aux`, `bibtex`, `orcid`, `label` and `type`, and no `pid`.
- (B) The person-page export `https://dblp.org/pid/00/1.xml` carries `author/@pid` and keys of the form `homepages/<pid>`.
- (C) Name equality is not PID equality, and a name alone is not identity.

**VERDICT: REQUEST-CHANGES.** There is no implementation defect, and no stable ID needs to change. But the contract text, the dataset notes and the gate records state two claims as universal facts that (A)-(C) contradict: that a mention never carries a PID, and that the exact name string is the identity link. The D11 fixture also presents a name-only match as an accepted identity.

## Q1. Six concepts

| Concept | Separated? | Evidence |
|---|---|---|
| DBLP person entity | partly: identified only by the PID (`dblp-pid` namespace; `IdentityAnchor.DblpPerson`); ScholarChain's entity is CanonicalResearcher. Acceptable for Phase 3 | CONTRACTS.md:59; Namespaces.scala:12,150-154; StableIds.scala:81-82 |
| DBLP person record | yes: `src1:dblp:homepages/<pid>`, which matches (B). It assumes every `homepages/` `www` record is a single person, which is not established (X2) | StableIds.scala:239-266; parsers.py:243-244,258 |
| Publication author mention | yes: `am1:` / AuthorMention. The ingest and linked versions share one am1 ID (R3-N1 open) | Records.scala:66-75; Samples.scala:134 |
| PID explicitly supplied by a source | **not separated from an inferred PID.** `sourceAuthorIds` is documented as "given by the source", yet the linked mention puts an entity-resolution-attached PID there; the contract forbids source-supplied PIDs outright | Records.scala:63-64; author-mention.json:31-36; CONTRACTS.md:228-229 |
| Name-based candidate match | **not separated:** the only name decision is ACCEPTED at 0.98 on one name feature; MatchOutcome has no candidate state (Phase 5 policy) | match-decision.json:2-8,32-36; Samples.scala:279-297 |
| Verified identity match | **not separated from the candidate:** the D11 chain turns a name-only decision into a PID-anchored sr1 with nothing marking it as name-based | canonical-researcher.json:9-12,45 |

## Prioritized findings

**BLOCKING for Phase 3 acceptance**

1. **Contract text (domain-engineer; documentation correction).**
   - CONTRACTS.md:223-225 (mentions carry "no PID", universal; person entries "list name variants", unverified), :228-229 (no PID except from a person-record link), :242-244 (cites "The link is the exact name string" as fact) and :246-248 ("only as the result of this link").
   - Change: scope the no-PID statement to the bulk dblp.xml(.gz) under dblp.dtd. Name the person-page export as a PID-bearing format that is out of scope. Restate exact-name equality as candidate name evidence, not PID evidence and not identity by itself (acceptance is Phase 5 policy and a human decision), never stripping suffixes or treating alternate names as equal. Define source-supplied PIDs (a `dblp-pid` under the source's own provenance) versus entity-resolution-attached PIDs (SCHOLARCHAIN provenance citing `md1:` and `src1:`) in §5 AuthorMention and in the `Records.scala:63-64` doc. Update §10 item 11 and add a §11 note.
   - No ID or value change.
2. **The §7 rule message (domain-engineer; validation improvement, message and docs only).**
   - The rule (`Validation.scala:557-583`; CONTRACTS.md:500-511) cannot see the source format: am1 hashes `sourceType`, not the format. No PID-bearing format is in scope, so **keep the behaviour**.
   - Change the message at `:568-570` and the scaladoc at `:557-561`. They currently prescribe linking "by its exact name string" and say "carries no DBLP PID" without scope. Update the pinned strings (`ContractSuite.scala:121-131`, `ValidationSuite.scala:479`) and the comments (`ContractSuite.scala:40`, `Samples.scala:101-102`).
   - Keep the negative fixture.
3. **The D11 fixture conflates a candidate with a verified identity.**
   - `match-decision.json` is ACCEPTED at 0.98 on one name feature, and from it come the linked PID and the PID-anchored researcher. This contradicts the project's own `dblp.md:45` and manifest `:245-246,249` ("A matching name is never identity evidence on its own").
   - Option (b), within scope with no value change: label ACCEPTED/0.98 as an illustrative placeholder for a Phase 5 policy outcome, not a claim that name equality proves identity; state that the linked PID was attached by a name-based decision, not supplied by the source; and state that the PID anchor names the person record (source-backed, the PID is its key) while the mention's membership is name-based.
   - Option (a): UNRESOLVED, which leaves the linked mention and the anchor unsupported. Re-anchoring would change sr1 and cascade into ce1, au1, ge1, ev1, eb1, an1, several fixtures and the vectors. Not recommended for Phase 3.
   - Changing `decision` or `confidence` alone leaves md1 unchanged. **The human decides (new D-item).**
4. **Dataset notes (dataset-engineer; documentation correction plus a test fix).**
   - `dblp.md:38` (no PID, universal), `:39` (a PID exists only on a person record), `:40` (exact name as the link, stated as fact); manifest `:238`, `:250`.
   - Scope these to the bulk XML, cite the inspected DTD, name the person-page export as out of scope, and restate name equality as candidate evidence (keeping "Irene Cheng" ≠ "Irene Cheng 0001" and the note that aliases are unverified).
   - `test_manifest.py:467-472` pins the old phrases; update it in the same order to assert the bulk-XML scoping and that name equality is not called an identity link.
   - Optional: list the full DTD author attribute set at `dblp.md:14`.
5. **Orchestrator records (orchestrator).**
   - Stale "no external fact human-verified" statements (human-gate.md:3, :24; summary.md:3, :22).
   - The DBLP "release-date conflict" should be restated as "the collection's date, not a release date" (human-gate.md:56-57, :72; summary.md:17, :92).
   - F8 should be reframed: rows 7-8 are now human-inspected, and the name link needs restating, not evidence. A-L3 (F9) is resolved for the bulk format and reframed as a format-scoping issue.
   - Question 10: recommend no universal validator rule in Phase 3 (provenance cannot record the format), a fixture test only, and defer.
   - summary.md:85 overclaims.
   - The worksheet cites `audit-report-05.md` (now this file) and says "the repair responds to it" before a repair exists.

**OPTIONAL**

6. A cross-record check of the §3.6 citation rule: a SCHOLARCHAIN record carrying a `dblp-pid` (in `sourceAuthorIds`, `externalIds` or `identityAnchor`) must cite an `md1:` and a `src1:` that yields that PID. This makes the finding-1 split enforceable; it adds checks only, with no ID change (review 04 A-L1, F9). Owner: domain-engineer.
7. The unsourced nameVariant "A. Sample" (`canonical-researcher.json:17-20`, `Samples.scala:146`): drop it or label it illustrative. sr1 is unchanged. Needs a §11 note (F10, A-N2). Owner: domain-engineer.
8. `parsers.py:225-232` silently ignores an `author/@pid` in bulk input. Pin with a test that it is never emitted as a PID, or report it as undeclared under the DTD. Owner: dataset-engineer.
9. Manifest wording (dataset-engineer): `:111-112` and `:128` call 2026-09-14 a conflicting date (restate it as the collection or page publication date, not a snapshot date); `:209` should add the DTD's own date, 2023-05-10 (human-inspected), beside the listing time; `:776` the Crossref "without sign-up" statement is now human-inspected.

**DEFERRED**

- X1: refine the §7 rule for PID-bearing formats in the phase that adds one (needs a format marker or a new `src1:` form; human sign-off).
- X2: check on real person records whether every `homepages/` `www` record is a single person. The reviewer's unverified knowledge: DBLP also has disambiguation profiles under `homepages/`. Phase 4/5.
- X3: a candidate versus verified distinction in Phase 5 match policy (no wire change now).

**No change needed:** `src1:`, `DblpPersonKeyPrefix`, `dblpPidOfPersonRecord`, the `dblp-pid` normalization, the synthetic person sample, the homonym-suffix tests, the `assertsDblpPidEquality` token tests, and the cross-module tests.

## Dataset metadata against the human's §3 observations

- No direct contradictions; the universal PID statements are covered in findings 4 and 9.
- Crossref's announcement date is handled correctly. The DBLP 2026-09-14 date is treated as "conflicting" but never used as a label (wording only). No ORCID date is invented.
- No confusion between API access and bulk download found. Minor: that the OpenAlex LICENSE.txt license applies to API responses is an inference.
- No "all Crossref abstracts reusable" statement; the manifest is stricter than the human's wording.
