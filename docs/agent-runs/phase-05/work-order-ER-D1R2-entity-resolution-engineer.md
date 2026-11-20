# Work order ER-D1R2: entity-resolution-engineer, repair of review R-ER-D1-2

**Authority:** human decision H16 (2026-11-17, §8.3 approval after the ER-D1R overrun), the review and repair process (H15), and O15 as amended by H16. Owner: entity-resolution-engineer, the only editing agent running.

**Scope:** only the R-ER-D1-2 findings plus H16 Q2, in the ER-D1 files: `Adjudication.scala`, `AdjudicationSuite.scala`, the adjudication resources if strictly needed, and ER.md §14.

**Off limits:**
- no ResolveRun wiring;
- no core change, no dependency, no network, no model call, no AWS.

**Do not change the prompt template text.** v1 stays as it is (H16 Q1).

## Rules

- **Budget: 30 minutes of editing, hard (H16). Stop editing at the limit.**
  - Run `date` at the start and after every 3 edits.
  - If an item is unfinished at 30 minutes, stop and report it as not done.
- **Validation is narrowed (H16):**
  - Run only `sbt -batch "entityResolution/test" > <scratchpad>/er-d1r2-test.log 2>&1; echo "sbt exit=$?"`, at most twice (once more after a fix).
  - **Do NOT run the full `sbt -batch check`.** The orchestrator runs and monitors it separately.
  - Report as soon as `entityResolution/test` has passed, or when the budget is reached.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools only.
  - Never write any `gold-set/labels/` path.
  - Make no Bash file writes.
- **Off limits:**
  - no staging or committing;
  - no `pkill`, and no `timeout` wrapper.
  - Report guard blocks verbatim and never retry them.
  - Keep Markdown and glob words out of Bash command text.
- **Scratchpad:** `<scratchpad>`.

## Items (priority order)

1. **MINOR-A:** in `adjudicate`, return a Left when:
   - the candidate's pair differs from the prior's `sourceId`/`targetId`;
   - `ctx.runId` differs from `prior.runId`.

   Also assert that the produced `decisionId` equals `prior.decisionId`. Test each mismatch.
2. **H16 Q2:** for a prior that carries any `AUTHORITATIVE_DIFFERENT*` reason code (or otherwise violates an authoritative-ID restriction), **every** answer is a Left: ACCEPT, REJECT and ABSTAIN.
   - The Left message names it as a routing or integrity error, for example with the prefix `LLM_ROUTING_INTEGRITY_ERROR`.
   - Remove the persistable UNRESOLVED/`LLM_O8_REFUSED` Right, and keep or retire the `LLM_O8_REFUSED` code consistently in the vocabulary and the docs.
   - Test all three answers on such a prior, both the directly built LLM_ELIGIBLE+AUTH_DIFF shape and the pipeline shape.
   - Update ER.md §14.4 and §10.5 references to match.
3. **NIT-B:** in `adjudicate`, check `templateSha256` and `promptVersion` against the loaded template, and `candidateKind` against the candidate. Test it.
4. **NIT-A:** correct the escapes text at ER.md:1370-1371 and 1386, writing the escapes inside a fenced code block so they survive. Reconcile ER.md:1449-1457 with the code after item 2.
5. **NIT-C:**
   - test a `\u`-escaped surrogate-pair key against a raw emoji key (a duplicate);
   - test about 8k nesting depth within 16 KiB;
   - rewrite the invisible test literals as `\u` escapes.
6. **NIT-D:** run the length check before `jsonTrim`.

## Report

The §7 report contract, plus:
- a finding-by-finding table with test names;
- the `entityResolution/test` result line;
- the timing (start, and the time editing stopped).

The full check result will be the orchestrator's.
