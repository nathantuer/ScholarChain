# Work order ER-F4: entity-resolution-engineer, path placeholder, the B5 check, labeling-file alignment

**Authority:** **H23** (HQ2, HQ3; preparation for manual labeling). Owner: entity-resolution-engineer, the only editing agent running.

## Items

1. **HQ2: a path placeholder (documentation only).**
   - Replace every occurrence of the absolute private path and the macOS username (`<home>/…`, `<user>`) in committed module documentation with `<private queue root>`. That covers ER.md and `gold-set/queue/LABELING.md`; Grep the whole module, including Scala comments.
   - Keep the meaning: the queue lives in a private directory outside Git that the human chooses.
   - Do not touch `docs/agent-runs/**`, which the orchestrator owns.
2. **HQ3: the read-only B5 check.** Use python3 `-I`, printing to stdout only, over run h1 (`<scratchpad>/p5-er-run-h1/derived/entity-resolution/run=run-5a1e3c00-0000-4000-8000-0000000000e1/`): `cluster-report.json`, `canonical-researchers`, `resolved-works`, `match-decisions` and `resolved-decisions`.
   - For each of the 6 merges (1 `r1:orcid`, 5 `w1:doi`), determine the member sets of the clusters that were joined.
   - List every pairwise decision whose two sides fall in **different** pre-merge clusters of that merge. Give each decision's ID, kind, path, outcome (pairwise and final), score and reason codes.
   - Report per merge: the count of REJECTED, UNRESOLVED, CONFLICT and ACCEPTED decisions that cross between the merged clusters.
   - If the pre-merge membership cannot be reconstructed from the outputs, say exactly what is missing.
   - No file writes.
3. **Labeling-file alignment (read only).** For the t360 queue (`<private queue root>` = `<private queue root>/hp5-run-a-t360/labeler/`):
   - Confirm that `labels-template.csv` row *n* has the same `itemId` as `queue.csv` row *n* and `queue.jsonl` line *n*, for every n.
   - Report the `queue.csv` column headers in order, and how many rows contain embedded newlines.
   - Say whether `Labels.read` accepts a labels file with the template's exact header and rows in any order. Answer from the code; do not create a file.

## Rules

- **No labels.** Never create, prefill or suggest a label, or any path under `gold-set/labels/`.
- **No network, AWS, model calls or downloads.** Inputs are read only.
- **Writes:** only Markdown and comment edits in `modules/entity-resolution/**`, with the Edit tool. No code or behaviour change, and no Bash file writes.
- **Budget: 20 minutes, hard.** Run `date` at the start and the end.
- **Validation.**
  - If only Markdown changed, no sbt run is needed; Markdown is not a relevant file under §8.1 rule 3.
  - If any `.scala` comment changed, run `sbt -batch "entityResolution/test" > <scratchpad>/er-f4-test.log 2>&1; echo "sbt exit=$?"` once.
  - Do NOT run the full check.
- **Guard blocks:** report them verbatim and never retry. Keep globs, `.*` regex words, Markdown and the test-marker path out of Bash text.
- **Scratchpad:** `<scratchpad>`.

## Report

The §7 contract, plus:
- the lines changed;
- the B5 table, per merge;
- the alignment result and the column list;
- the answer on `Labels.read`;
- the `date` readings.
