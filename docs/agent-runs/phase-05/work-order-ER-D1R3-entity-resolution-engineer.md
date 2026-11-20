# Work order ER-D1R3: entity-resolution-engineer, repair of review R-ER-D1-3

**Authority:** H16 (the gate: repair, verify, obtain review approval before ER-D2), the review and repair process (H15), and O16 (the interim reading of H16 Q2). Owner: entity-resolution-engineer, the only editing agent running.

**Scope:** only the R-ER-D1-3 findings, in `Adjudication.scala`, `AdjudicationSuite.scala` and ER.md §14 / §10.5.

**Off limits:**
- no change to the prompt template or schema resource;
- no ResolveRun wiring;
- no core change, dependency, network, model call or AWS.

## Rules (as in H16)

- **Budget: 30 minutes of editing, hard. Stop editing at the limit.**
  - Run `date` at the start and after every 3 edits.
  - If an item is unfinished at 30 minutes, stop and report it as not done.
- **Validation:**
  - Run only `sbt -batch "entityResolution/test" > <scratchpad>/er-d1r3-test.log 2>&1; echo "sbt exit=$?"`, at most twice.
  - **Do NOT run the full `sbt -batch check`;** the orchestrator runs and monitors it.
  - Report as soon as the tests pass, or when the budget is reached.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools only.
  - Never write any `gold-set/labels/` path.
  - Make no Bash file writes.
- **Off limits:**
  - no staging or committing;
  - no `pkill`, and no `timeout` wrapper.
  - Report guard blocks verbatim and never retry them.
- **Tool note:** the Edit and Write tools turn a typed backslash-u escape into the literal character. Keep using the `cp(0x...)` helper and hex spelling, and never place invisible characters in files.
- **Scratchpad:** `<scratchpad>`.

## Items (priority order)

1. **MINOR-B (O16):** `authoritativeViolation` counts an `exactId.<ns> = -1` feature only when `<ns>` is an **authoritative** namespace, using the existing namespace and authority definitions (for example `ExactNamespace.fromKey` and its authority flag).
   - An unknown namespace key fails closed and counts as a violation.
   - Tests:
     - `exactId.repo-url = -1` alone on an otherwise LLM_ELIGIBLE work pair stays sendable and adjudicates normally;
     - an authoritative feature at -1 is still a Left;
     - an unknown key at -1 is a Left.
   - Update ER.md:1333-1334 and 1468-1469, and §14.1, to say "authoritative namespaces only".
2. **NIT-E:** also treat any `EXACT_DIFFERENT_<NS>` reason code for an authoritative namespace as a violation. Test the directly built shape.
3. **NIT-F:** `adjudicate` returns a Left unless `candidate.candidateId` is among the prior's provenance `sourceRecordIds`. Test it.
4. **NIT-G:**
   - make the 8k-depth test meaningful: a well-formed deep answer whose only error is the depth or nesting shape, asserting the specific error, or a direct ujson parse succeeding;
   - make `buildRequest` reject a template other than the loaded one, or validate it against `PromptTemplate.load()`. Test it.

## Report

The §7 report contract, plus:
- a finding-by-finding table with test names;
- the `entityResolution/test` result line;
- the timing.
