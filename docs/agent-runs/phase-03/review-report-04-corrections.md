# Review 04 scope B corrections (orchestrator, 2026-11-05)

Corrections to the orchestrator's acceptance records for each review 04 scope B finding. No file outside `docs/agent-runs/phase-03/` was changed.

| Finding | Correction |
|---|---|
| B-M1 (MEDIUM) | `human-gate.md` D1 now covers §10 **items 1-10 only**. New row **D1a** marks item 11 (`src1:`, the §3.6 citation rule, the §7 PID-equality rule, and the A-L2 breadth) as ☐ outstanding, "The human has not yet seen this item". The D11 row and `summary.md` §4, the `src1:` bullet and §11 say the same. §6 item 2 lists D1a |
| B-L1 (LOW) | `review-report-04.md` is now archived. `human-gate.md` §3 and `summary.md` (status line, §10) state the actual review 04 verdicts: scope A APPROVE, scope B not accurate and corrected here |
| B-L2 (LOW) | The worksheet header says the evidence records are part of the uncommitted change set (untracked until the human commits), not "committed" |
| B-L3 (LOW) | Worksheet rows 8 (`homepages/<pid>` person-key convention) and 9 (exact-name link rule) added, with "no evidence record" and their D11 dependency. Row 7 notes that the §7 rule assumes its claim. F8 covers all three claims. H1 in `human-gate.md` mentions rows 8-9 |
| B-N1 | Worksheet §A heading cites `review-report-02.md` as the source of the seven URLs |
| B-N2 | Row 5d says the evidence is a `<meta property="dc:title">` tag, not visible text, and how to check it |
| B-N3 | F7: R3-N7 owner "test-engineer or dataset-engineer"; R3-N8 cites manifest `:597`. F3 uses the human's wording ("with a pinned YAML dependency") without "or vendor it" |
| B-N4 | Review 01 is described the same way in both files: "All fixed, or fixed in code with the remaining choice deferred to the human (M5 staging, M7 external truth, L10)" |
| B-N5 | No change. The count in `verification-integrated-04.md` is a point-in-time inventory, and its row says so by listing it as the count at that time |
| Scope A follow-ups | A-L1 to A-L3 → `human-gate.md` F9; A-N1 and A-N2 → F10. Not routed in Phase 3: they are the orchestrator's proposal for Phase 4, for the human to confirm. The human's D12 covers only the **review 03** NITs; it does not cover these review 04 items (corrected wording, R5-N3) |

## Independent re-check (code-reviewer, dispatch 15)

Verdict: **NOT FULLY ACCURATE**. All nine B findings are corrected or needed no change; worksheet rows 8-9 match `datasets/schemas/dblp.md:39-40` and the code (`StableIds.scala:240,251,259`); there are no acceptance, signature or human-verification claims (the §7 lines are blank); F9 and F10 carry A-L1 to A-L3, A-N1 and A-N2. Remaining wording issues, all in orchestrator records, were fixed after the re-check as follows:

| Finding | Fix applied by the orchestrator (not re-reviewed) |
|---|---|
| R5-L1 (LOW): D1 was recorded as covering items 2 and 8 in their current form, but the D11 repair changed them after D1 (CONTRACTS.md §11.3) | D1 now covers "items 1-10 as they stood when D1 was given", and states that items 2 and 8 changed afterwards. D1a covers the changes to items 2 and 8 plus item 11. `summary.md` §4 matches |
| R5-N1: "committed" real and DBLP samples | `human-gate.md` §2 row 1 and worksheet §D item 2 say the samples are in the uncommitted change set |
| R5-N2: the re-check was cited before it existed; "All were corrected" although B-N5 needed no change | This section now records the re-check; `human-gate.md` §3 and `summary.md` §10 state B-N5 as "no change" and that the final fixes were not re-reviewed |
| R5-N3: D12 overstated as covering review 04 NITs | Corrected in the scope A row above |
| R5-N4: A-L3 owner | F9 names dataset-engineer (evidence, through F8) and the human (H1 rows 7-9) for A-L3, then domain-engineer |
| R5-N5: row 7 called `author/@orcid` an orchestrator recollection | Row 7 cites the schema note's unevidenced assertion (`datasets/schemas/dblp.md:32,38`) |

Gate position (reviewer): with R5-L1 reworded, the README Phase 3 gate is blocked **only by human items**: H1 (worksheet rows 1a-9, plus B1 and B2 as recommended); the D1 check of the complete contract; D1a (item 11, the A-L2 breadth, and the post-D1 changes to items 2 and 8); and review 03 question 10. No agent-side code or contract repair blocks the gate.
