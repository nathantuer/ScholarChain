# Review R-ER-F2 (code-reviewer, read-only), 2026-11-19

Archived by the orchestrator from the reviewer's hand-back. This is an AI verdict, not human acceptance.

**Verdict: REQUEST-CHANGES.** Only documentation changes are needed, and they wait on a human decision. The queue artifacts and the run outputs are correct.

The reviewer relied on the orchestrator's check: exit 0, ER 587, marker `b421e7aa…840c`.

## Verified (PASS)

1. **Blinding.** The labeler files contain no IDs, scores, outcomes, paths, states, strata, bands, splits or candidate IDs. The template's label columns are all blank. No MATCH or UNSURE appears anywhere, and no `labels` path exists.
2. **Traceability and counts.**
   - Each of the four files has 300 rows, and item order agrees. The split is 209 test and 91 dev, as in the manifest.
   - Fill is 64 = 15 + 49 shortfall. The cells' available counts sum to 58,578 (20,935 researcher and 37,643 work).
   - Every item has its source records and URLs. No item is NOT EVALUABLE.
3. **Provenance.** The manifest inputs match the h1 run manifest: er-v1, no adjudication argument, and `cluster-merge` in policyVersions.
   - The summary counts match the report.
   - The cluster report shows 1 `r1:orcid` merge, 5 `w1:doi` merges, 0 unmergeable, and 125 ACCEPTED→CONFLICT.
   - A spot check of h2 agrees.
4. **The §15.8 hashes** agree with the manifest `files` and with the orchestrator's recomputation.

## Findings

- **F-1 MAJOR (human decision; blocks Phase 5 acceptance: yes).** The queue's location in the repository contradicts the stated privacy contract.
  - `queue.jsonl` holds 107 `https://orcid.org/` lines, plus real names and affiliations.
  - ER.md:2097-2098 and LABELING.md:4-6 say nothing of the kind is committed, as does the ER-E1 order. H8 says raw ORCID personal data stays outside Git.
  - These are ORCID iDs asserted by OpenAlex and Crossref in public metadata, not raw ORCID API records.
  - The files are untracked; nothing has leaked.
  - **Orchestrator note:** the ER-F2 work order (step 4, written by the orchestrator) directed the write location. This is not an agent defect.
- **F-2 MINOR (blocks the commit: yes).** Several statements in ER.md and LABELING.md are now stale: ER.md:1237-1238, 1250-1251, 1429-1432, 1443-1445, 1982-1984, 2186, 2233-2234, and LABELING.md:4-6.
  - The pair-fallback risk check at ER.md:2233 is still unrun on real data.
  - A documentation-only order follows the F-1 decision.
- **F-3 MINOR (blocks: no).** The full input hashes were not in the Hadoop manifest. **Closed by the orchestrator:** the full sha256 values of both HP5 match-candidates parts are now recorded in `ER-F2-report-and-verification.md`.
- **F-4 NIT (blocks: no).** "1,421 resolved works" counts source works; there are 542 canonical work clusters. **Corrected** in the orchestrator's report.
- **F-5 NIT (blocks: no).** No test pins the committed queue's blinding or its hashes.
- **F-6 INFO.** The directory has mode 700; no impact.
- **F-7 INFO (blocks: yes, unless the human accepts it).** README:1231-1232 asks for per-path metrics including LLM-adjudicated.
  - The LLM path was not run (DP-3), so it cannot be reported.
  - The work path cells hold 1–5 items. 66 work items are test items.

## Human questions

- **Q1 (F-1):** commit the queue as it is; commit it without ORCID-derived fields (a generator change); or keep it uncommitted, with hashes only. Then amend ER.md §15.4 and LABELING.md to match.
- **Q2:** queue size, option A or B in the labeling package.
- **Q3 (F-7):** the LLM path, through DP-3 or by accepting the gap; and whether to accept work per-path figures that rest on 1–5 items.
- **Q4:** blinding is by protocol only. `sealed/` sits next to `labeler/`, and the labeler has seen reports that describe the strata. Accept this as a threat to validity?
- **Q5 (F-3):** record the full input hashes. The orchestrator has done this.
