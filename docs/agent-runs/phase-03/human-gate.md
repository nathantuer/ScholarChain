# Phase 3 human gate

> **STATUS (2026-11-07): Phase 3 ACCEPTED by the human on 2026-11-07 (§7; reviewer: Nathan Tueres). The Phase 3 implementation was committed locally as `bc936e038dffe1c620d302d7633a739f960edd9a`, now recorded as the accepted commit hash in §7. Still pending: the final acceptance-documentation follow-up commit, and the push to GitHub. Phase 4 has not been authorized.** All agent work is complete. The orchestrator's final verification passes (`verification-integrated-06.md`). The final independent review is **APPROVE with no blockers** (`review-report-06.md`). On 2026-11-07 the human confirmed H1, D1, D1a, D2-D12, D13, Q10 and X1-X3 (§4; instruction recorded verbatim in `prompt-decision-record.md`). All six README Phase 3 gate conditions in §2 are human-confirmed (2026-11-07). The human accepted all §5 risks and, on 2026-11-07, formally accepted Phase 3 (§7), based on the existing verification record. The optional rerun of the checks (§6 item 3) was explicitly waived in favour of `verification-integrated-06.md`. What remains (human only): the acceptance-documentation follow-up commit and the push (§6).
>
> **Legend:** ☑ = completed (a check the orchestrator observed itself, or a decision the human explicitly confirmed) · ◐ **agreed in principle** = endorsed by the human on 2026-11-05 as a proposed decision (superseded where §4 now shows ☑) · ☐ **outstanding** = required before or at acceptance · ☐ **optional** = not required.

- Phase: 3, contracts, configuration and dataset manifests (README lines 1051-1105)
- Base commit: `7207c1ee8392ffbe9029289518d3e8a0fd40a123` (= `origin/main` at start)
- Work orders (verbatim): `prompt.md`; `prompt-final-repair.md` (2026-11-05); `prompt-final-audit.md` (2026-11-06; the human's verified external evidence is in its §3-§4); `prompt-decision-record.md` (2026-11-07; the human's decision confirmations)
- **Start here:** `morning-handoff.md`

## 1. Phase record

`prompt.md` · `prompt-final-repair.md` · `prompt-final-audit.md` · `progress-ledger.md` · `dispatch-log.md` (21 dispatches) · `shared-contract.md` (S1-S5, amendments A1 and A2) · work orders `work-order-*-01.md`, `repair-work-order-*.md`, `repair-work-order-round2.md`, `repair-work-order-round4.md` · agent reports `agent-report-*.md` · repairs `repair-01-*`, `repair-02-*`, `repair-03-domain-engineer.md` · reviews `review-report-01.md` to `-04.md`, `review-report-04-corrections.md`, `audit-report-05.md` (DBLP impact assessment), `review-report-06.md` (final) · verification `verification-integrated-01.md` to `-06.md` · `h1-spot-check-worksheet.md` · `summary.md` · `morning-handoff.md`.

## 2. README Phase 3 gate

| Gate item | Evidence (orchestrator-observed unless noted) | Human check |
|---|---|---|
| Every record has provenance | All 20 records plus RunManifest validate provenance (S4 minimum); every real sample carries an S3a label; a PID attached by entity resolution must cite its `md1:` decision and a matching `src1:dblp:homepages/<pid>` (new validation, round 4) | ☑ |
| Wire-format contract tests pass | `verification-integrated-06.md`: `sbt -batch check` exit 0, core 177/177 (ContractSuite 39, with 21 frozen examples, 10 negatives and pinned field sets; StableIdVectorSuite 26, with independent Python vectors), cross-module 16/16 | ☑ |
| Dataset manifest validation passes | `validate_manifest.py` exit 0 (4 selected, 5 candidates, 26/26 evidence records, 11 human-inspected facts); Python suite 238/238. **Outside `sbt check`** until F3 | ☑ |
| Sample scripts do not silently fetch large files | Sample modes are bounded (256 KiB per record and file, 1 MiB hard maximum). Full mode needs `--full-retrieval`, a committed manifest, a destination ignored by a committed `.gitignore` (none exists, so it **fails closed**) and a committed exact-match P9 approval (none exists). Full retrieval stays disabled (D3) | ☑ |
| Pair-ordering and time-window tests pass | PairSuite 17 and ValidationSuite 30 pass (`verification-integrated-06.md`) | ☑ |
| No dataset license, identifier or source invented | **Human-inspected (reported 2026-11-06)** for the official sources in `prompt-final-audit.md` §3-§4; transcribed in `h1-spot-check-worksheet.md` with each row labelled H, A or both. Agent evidence: 26 records. Agent-only, not human-inspected: B1 (OpenAlex LICENSE.txt), B2 (Crossref retrieve-metadata) and section C. Unsupported and rescoped: row 9 (the exact-name link rule). The final reviewer found no invented license, identifier or source. The human confirmed the transcription on 2026-11-07 (H1) | ☑ |

## 3. Review status

- Reviews 01-03: REQUEST-CHANGES, then BLOCKED-ON human; all agent findings fixed or deferred to the human.
- Review 04: the D11 repair APPROVE; the acceptance records were corrected (`review-report-04-corrections.md`).
- Audit 05 (2026-11-06, `audit-report-05.md`): the human's DBLP evidence (the bulk DTD has no `author/@pid`; the person-page export has `author/@pid`; a shared name alone is not identity) contradicted universal claims in the contract text, the dataset notes and the D11 example. **No implementation defect, and no stable ID change.** Repair round 4 (dispatches 17-18, interrupted by the human after about 7 hours, then completed by the approved sequential recovery dispatches 19-20) fixed findings 1-4 and 6-9.
- **Final review 06 (`review-report-06.md`): APPROVE, no blockers.** Optional items O1-O8: O1 (stray `.pyc` files) and O3 (worksheet text) are since fixed; the rest are in §5a.

## 4. Decisions

Quoted text in the "Human position" column is the human's wording from `prompt-final-repair.md` (2026-11-05) or `prompt-final-audit.md` (2026-11-06). The "Status" column records the human's explicit confirmations of **2026-11-07** (`prompt-decision-record.md`), quoted there. These confirm the decisions; they are **not** the final Phase 3 acceptance, which is only the §7 statement.

| ID | Decision | Human position | Status |
|---|---|---|---|
| H1 | **Gate 6:** external facts. The human's reported inspections are transcribed in `h1-spot-check-worksheet.md` (rows 1a-8, 10, 5e, B3). Row 9 (the exact-name link) is unsupported as an identity rule and was rescoped. B1 and B2 are agent-only | Sources inspected and reported on 2026-11-06 | ☑ **confirmed by the human (2026-11-07):** "the spot-check worksheet accurately transcribes the human's November 6, 2026 source inspections; B1/B2 are agent-only, and row 9 is unsupported as an identity rule." B1 and B2 stay agent-only (not human-inspected) |
| D1 | Stable-ID sign-off, CONTRACTS.md §10 items 1-10 as they stood when D1 was given | "Proposed stable-ID formulas acceptable subject to checking the complete contract and vectors." | ☑ **approved by the human (2026-11-07):** "approve CONTRACTS.md §10 items 1–10, including the previously approved D1a changes" |
| D1a | **New or changed since D1:** §10 items 2 and 8 (changed by the D11 repair) and item 11: the `src1:dblp:homepages/<pid>` reference; the §3.6 citation rule, **now enforced** by `attachedPidCitationErrors` (round 4); the §7 rule rejecting DBLP-PID-equality vocabulary for `am1:` mentions, **rescoped in round 4** to the bulk XML (behaviour unchanged, message rewritten). The rule's breadth: too narrow (`pidEqual` passes), too broad (`DBLP_PID_ABSENT` is rejected) | Reviewed by the human in its round-4 form (2026-11-07) | ☑ **approved by the human (2026-11-07):** "approve the current §10 items 2, 8 and 11, the src1: citation requirements, and the documented §7 token-rule limitations; defer refinement to F9." The token rule's breadth stays as documented; refinement is F9 |
| D2 | P9 approval format | "Require a dedicated, strict, exact-format P9 approval file, e.g. docs/agent-runs/approvals/p9-*.md, with whole-file parsing. This is a Phase 4 implementation requirement. Do not create any approval now." No approval exists | ☑ confirmed by the human (2026-11-07); F1 |
| D3 | Full retrieval staging | "Keep full dataset retrieval disabled until Phase 4; do not enable a staging destination or modify .gitignore now." Unchanged | ☑ confirmed by the human (2026-11-07); F2 |
| D4 | Python tests in `sbt check` | "Integrate Python dataset tests and manifest validation into sbt check in Phase 4, with a pinned YAML dependency." | ☑ confirmed by the human (2026-11-07); F3 |
| D5 | Snapshot labels | "Accept colon-free snapshot labels, but defer release pinning to Phase 4." Nothing is pinned | ☑ confirmed by the human (2026-11-07); F4 |
| D6 | Sample scope | "Accept the documented public bibliographic samples as currently scoped." | ☑ confirmed by the human (2026-11-07) |
| D7 | 4 MiB bound for undeclared-size pages | "…without implying approval for large downloads." | ☑ confirmed by the human (2026-11-07) |
| D8 | Synthetic ORCID iDs | "Accept synthetic ORCID IDs for tests only, with the ISNI-range caveat documented." | ☑ confirmed by the human (2026-11-07) |
| D9 | Typesafe Config 1.4.9 | "Ratify Typesafe Config 1.4.9 for HOCON, retaining the EMR compatibility caveat." | ☑ confirmed by the human (2026-11-07); F5 |
| D10 | Guard and hook improvements | "Defer factory guard and hook improvements to a Phase 4 preamble, preserving the existing guards." No constitutional file changed | ☑ confirmed by the human (2026-11-07); F6 |
| D11 | The match-decision example's provenance chain | "FIX NOW before Phase 3 acceptance." Fixed (repair 03), APPROVE (review 04); then rescoped in round 4 after the DBLP evidence (APPROVE, review 06) | ☑ confirmed by the human (2026-11-07); repair complete |
| D12 | Review 03 NITs | "Defer review 03 NITs to Phase 4, preserving a precise follow-up list." | ☑ confirmed by the human (2026-11-07); F7 |
| **D13** | **New (audit 05 finding 3):** the D11 example `match-decision.json` is `ACCEPTED`, 0.98, on one exact-name feature, now labelled an **illustrative placeholder** for a Phase 5 policy outcome, not a claim that name equality proves identity. Option (b), current: keep it labelled. Option (a): change the outcome to `UNRESOLVED`; md1 is unchanged, but the linked mention and the PID-anchored researcher would then be unsupported, and re-anchoring would change sr1 and cascade into ce1, au1, ge1, ev1, eb1, an1, several fixtures and the vectors | Decided (2026-11-07) | ☑ **decided by the human (2026-11-07):** option (b). "retain ACCEPTED/0.98 solely as an explicitly labeled illustrative placeholder; do not change stable IDs or fixtures." Revisit with the Phase 5 match policy (X3) |
| **Q10** | Should validation also reject a DBLP-provenance AuthorMention carrying a `dblp-pid`? | Decided (2026-11-07) | ☑ **decided by the human (2026-11-07):** "no universal prohibition on DBLP author PIDs; source-backed PIDs must follow source format and provenance, while Phase 3 remains scoped to bulk XML." No validator rule is added; the existing fixture test and parser test (a bulk `author/@pid` is never emitted) stay |
| **X1-X3** | Deferred items (CONTRACTS.md §10.1): X1 a format-aware §7 rule for PID-bearing DBLP formats; X2 whether every `homepages/` record is a single person; X3 candidate versus verified match states (Phase 5) | Decided (2026-11-07) | ☑ **approved by the human (2026-11-07):** "approve as documented deferrals, with no implementation now." |

## 5. Remaining risks

- Stable IDs and labels are proposals until D1, D1a and the §7 acceptance; v1 field sets can change in place until sign-off (CONTRACTS.md §9.1).
- The fixtures were generated from code and then frozen; only the hashed-ID vectors are independent. The claim that round 4 left other fixtures byte-identical rests on an agent comparison against earlier build copies, because there is no git baseline.
- The D11 example remains `ACCEPTED` on a name-only feature, labelled as a placeholder (D13).
- No release is pinned; the DBLP samples are the head of the daily dump (2014 encyclopedia chapters), not a monthly release.
- The person-page export evidence is human-inspected only (HTTP 202 to the agent).
- **The Python suite (238) and the validator are outside `sbt check`** and the Stop hook (F3); they also read `h1-spot-check-worksheet.md`, so that file's row IDs and status prefixes must not change, and it must be committed with `datasets/**`.
- `.gitignore` has no `__pycache__` rule: running Python without `-B`, or `py_compile`, creates untracked files under `datasets/` that enter the test-marker hash.
- Typesafe Config may clash on the EMR classpath (F5). The Stop hook collides with parallel subagents (F6); two background agents also stalled for about 7 hours in round 4.

## 5a. Phase 4 follow-ups (a proposal; none is authorized for execution)

- **F1 (D2):** a dedicated `docs/agent-runs/approvals/p9-*.md` path with a whole-file exact format; single use; approver versus committer.
- **F2 (D3):** the staging destination and its root `.gitignore` rule (build-engineer); count only the root `.gitignore`.
- **F3 (D4):** wire the Python suite and the validator into `sbt check` with a pinned YAML dependency, **and add a `__pycache__`/`*.pyc` ignore rule** (build-engineer, dataset-engineer).
- **F4 (D5):** pin releases after approved retrievals. The DBLP 2026-09-14 date is the collection page's date, not a snapshot date.
- **F5 (D9):** check for a `com.typesafe:config` clash on EMR.
- **F6 (D10):** factory-engineer: the Stop hook versus parallel subagents (shared sbt socket, "inputs changed"), the heredoc over-blocks, and the stall of background agents (about 7 hours with no output).
- **F7 (D12):** R3-N1 to N9, as listed in review 03.
- **F8:** agent evidence for the person-page export, if it becomes reachable; otherwise keep it human-only.
- **F9:** the D1a breadth decision for the §7 token rule; and, in Phase 5, check that a cited `md1:` concerns the record (review 06 O8).
- **F10:** review 04 A-N1 (OPENALEX upstream snapshot in `match-decision.json`); review 06 O4 (the OpenAlex `api_access` wording should keep "under documented conditions"), O6 (cross-reference the DTD `person` element in CONTRACTS.md §3.6) and O7 (person-record names are shown only on synthetic records).
- **X1-X3:** see §4.

## 6. Pre-commit checklist (human)

1. ☑ H1 transcription confirmed by the human (2026-11-07). B1 and B2 remain agent-only (optional; not inspected by the human).
2. ☑ D1, D1a, D2-D12, D13, Q10 and X1-X3 confirmed by the human (2026-11-07; §4).
3. ☐ **Optional:** rerun `python3 -B datasets/scripts/validate_manifest.py`, `python3 -B -m unittest discover -s datasets/tests -v` and `sbt -batch check` (expected: exit 0; 238 OK; 177 + 16 passed).
4. ☐ **Outstanding:** stage the Phase 3 files: the two modified build files, `datasets/**`, `modules/core/**`, `tests/src/**` and **`docs/agent-runs/phase-03/**` together** (the validator reads the worksheet). Confirm that no `.claude/.last-test-run`, `.claude/settings.local.json`, `.env*`, `__pycache__` or `*.pyc` is staged.
5. ☐ **Outstanding:** commit; record the hash in `commit.txt`.
6. ☐ **Outstanding (human only):** push.

## 7. Acceptance statement

> I have reviewed the Phase 3 contracts, configuration and dataset manifest, the review record ending with `review-report-06.md`, and the verification evidence in `verification-integrated-06.md`. I ☑ accept ☐ do not accept Phase 3. H1 transcription: ☑ confirmed. Decisions in §4 (D1-D13, Q10, X1-X3): ☑ confirmed as recorded. Risks in §5: ☑ accepted.

- Reviewer: Nathan Tueres
- Date: 2026-11-07
- Accepted commit hash: bc936e038dffe1c620d302d7633a739f960edd9a
