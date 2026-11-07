# Review report 06: final independent review (code-reviewer, Phase 3 dispatch 21, 2026-11-06; as returned, condensed)

Read-only; no commands run; relies on `verification-integrated-05.md`. Scope: the working tree against HEAD `7207c1e` (build files, `modules/core/**`, `datasets/**`, `tests/src/**`), focused on round 4 (dispatches 17-20). The gate documents were excluded on purpose.

**VERDICT: APPROVE. BLOCKERS: none.**

## Audit-05 findings 1-4 and 6-9: all closed

| Finding | Evidence |
|---|---|
| F1, contract text | CONTRACTS.md:223-253 (bulk scoping citing the DTD dated 2023-05-10: aux, bibtex, orcid, label, type; no pid; the person-page export out of scope (X1); two kinds of PID; the name-variants claim removed), :262-269 (candidate name evidence), §5 :386, `Records.scala:66-74`, §10 item 11 :703-716, §11.4 :805-846 |
| F2, the §7 message | `Validation.scala:622-654`, behaviour unchanged; pinned strings match CONTRACTS.md:538-541 character for character (`ContractSuite.scala:160-173`, `ValidationSuite.scala:479`); the negative fixture is kept |
| F3, D11 label (option b) | CONTRACTS.md:278-284, `Samples.scala:274-289`; `match-decision.json` keeps ACCEPTED/0.98, and the outcome is human decision D13 |
| F4, dataset notes | `dblp.md:14,36-44`; manifest `:184-214,302,314`; `test_manifest.py:467-494` asserts the new wording and the absence of the three old phrases |
| F6, citation check | `Validation.scala:246-293`, wired into AuthorMention (including inside WorkRecord), CanonicalResearcher, Venue, Institution and Topic; tests `ValidationSuite.scala:528-590`, `ContractSuite.scala:114-144` |
| F7 | "A. Sample" appears only in the CONTRACTS.md change log; `canonical-researcher.json` `["Alex Sample"]`, pinned |
| F8 | `test_samples.py:229-266`: bulk `author/@pid` is never emitted; a `person` element is reported; the samples contain no `author pid=` |
| F9 | manifest `:116-123,145-148` (2026-09-14 is the collection page's date, never a label), `:256-278` (the DTD's own date versus the listing time), `:858-877` (Crossref "no sign-up", human-inspected, B3) |

## Answers to the human's questions (`prompt-final-audit.md` §11)

1. **DBLP identity assumptions:** supported for the supported format. Every "no PID" statement is scoped to the bulk XML under dblp.dtd (human row 7; agent evidence `dtd-author-attributes.json`). The person-page export is acknowledged as PID-bearing and out of scope. Nothing claims that every mention lacks a PID or that a name match proves a PID. Open assumption: every `homepages/` record is a single person, recorded as X2.
2. **Format distinctions:** accurately documented (CONTRACTS.md:225-235, `Records.scala:66-74`, `dblp.md:38-42`, manifest `format.scope`). Nuance: the DTD's `person` element (O6).
3. **Stable IDs:** deterministic and internally consistent. No formula, tag, encoding or field order changed in round 4; the only frozen value change (`nameVariants`) is not an ID input. md1 `277e13c6…764c4a`, am1 `e5dcb26d…ea0889`, sr1 `acd8a317…284d8f` and au1 `8cb3a41f…fb863` match §11.3 and §11.4 and the vectors checked by StableIdVectorSuite. Caveat: byte-identity of the untouched files against repair 03 is an agent assertion that the reviewer could not reproduce (no git baseline).
4. **Fabricated identity evidence:** none found. The D11 chain is synthetic and labelled; the attached PID's citations are enforced by validation; the unsourced variant is removed; the bulk-PID fixtures use synthetic `zz/` keys; the real samples carry no `author pid`.
5. **Metadata and licensing:** properly sourced. `human_inspected` is on exactly 11 human-inspected, verified facts (enforced by tests); B1, B2 and section C carry none. 5 new agent evidence records are referenced. The person-page export is "agent verification unavailable (HTTP 202)", not worked around.
6. **Deliverables:** complete for the round-4 scope; open items are deferred (X1-X3) or the human's. Pre-existing gap: the Python tests are outside `sbt check` (F3).
7. **Technically ready for human acceptance:** yes.
8. **What remains for the human:** (a) sign off CONTRACTS.md §10 items 1-11; (b) final approval of D1-D12; (c) D13 (keep ACCEPTED/0.98 as a labelled placeholder, or change it; md1 does not change either way); (d) accept X1-X3 as deferred; (e) confirm the H1 transcription, and optionally inspect B1 and B2; (f) staging and release pinning; (g) route F3 and a `__pycache__` ignore rule to build-engineer; (h) final acceptance and the commit.
9. **Unresolved blockers:** none.
10. **Safe to commit after approval:** yes, once: (1) the 3 `.pyc` files are removed (since done by the orchestrator, `verification-integrated-06.md`); (2) after the gate-document edits, the validator and the Python suite are rerun if the worksheet changed (done, `verification-integrated-06.md`); (3) `sbt -batch check` is rerun and the new hash recorded (done: `84582a94…f4b3` over 150 files); (4) `docs/agent-runs/phase-03/` is staged with `datasets/**`, because the validator reads the worksheet; (5) nothing else unexpected is staged.

## OPTIONAL (not blockers)

- **O1.** Stray `.pyc` files and no `.gitignore` rule for them. The files are since removed; the ignore rule goes to build-engineer.
- **O2.** The validator and tests read the human-owned worksheet (`validate_manifest.py:97-99,608-617,669-673`; `test_manifest.py:551,558-559`). Row IDs, status cells and column counts must be kept, and the worksheet must be committed with `datasets/**`.
- **O3.** The worksheet text was stale (the 21 versus 26 count; rows 7 and B3; row 9's repair reference). Since fixed.
- **O4.** Manifest `:410-412`: the OpenAlex `api_access` value says "a free key" (agent wording) and omits the human's "under documented conditions".
- **O5.** The synthetic PID `00/0001` is format-plausible but labelled; changing it would cascade into sr1. Leave it.
- **O6.** CONTRACTS.md §3.6 does not mention the DTD's separate `person` element (noted only in `dblp.md:41`).
- **O7.** `dblp.md:41`: that person records give the person's name is shown only on synthetic records.
- **O8.** `attachedPidCitationErrors` cannot check that the cited `md1:` concerns the record (Phase 5).
