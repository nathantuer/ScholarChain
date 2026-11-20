# Work order ER-G3: entity-resolution-engineer, pre-live repairs and final labeling protocol (offline only)

**Authority:**
- **H24** (decision-register.md): A1–A11 and B1–B5 approved; DP-3 dependency approved; HQ-A and HQ-B decided; ER-G3 approved offline.
- **Reviews:** `review-R-ER-G1.md` and `review-R-ER-G1-2.md`.

**No AWS, credentials, network or live calls.** Owner: entity-resolution-engineer, the only editing agent running.

## Items

1. **HQ-B: cluster-caused changes (rule becomes `er-eval-compat-v3`).**
   - Today an LLM ACCEPT whose cluster rewrite changes another decision makes the run unevaluable (ER.md:2119-2120). Extend the rule so it **recomputes** the expected result deterministically:
     - take the base run's decisions;
     - replace only the targeted pairs with the adjudicated run's decisions for them;
     - rerun the existing deterministic cluster and canonicalization stage (the same code and policy as the run);
     - require that the adjudicated run equals this recomputation exactly, after the run-ID relabelling v2 already performs.
   - **Anything not explained by the recomputation is refused**, as today: an untargeted change, a dropped, added or duplicated decision, or a different policy, inputs or parameters.
   - Record in `inputs.compatibility`:
     - the cluster-caused pairs (count and IDs);
     - every stable entity ID (researcher or work) that differs from the base, with the reason;
     - a statement that every other stable ID is identical.
   - The evaluation reports cluster-caused pairs separately (their own path or label, e.g. cluster-rewritten), never as LLM-adjudicated.
   - **Tests:**
     - a targeted ACCEPT whose rewrite changes another pair passes, and that pair is reported as cluster-caused;
     - the same run with one extra unrelated change is refused;
     - an existing v2 case still behaves the same.
2. **MINOR-A.** Refuse a run whose recorded model ID or `modelVersion` starts with `fake-` (or is otherwise the fake adjudicator), even when the manifest says `replay` or `live`. **Test.** Real-data pass-path evidence then needs a different synthetic copy, with a non-fake model ID. Report what you used, or why it is not possible.
3. **MINOR-B.** Add an automated test that runs `Compatibility.check` across a real run-ID relabelling, using formula-derived `md1:` IDs (the `StableIds` formula), not synthetic IDs. It must pass for a correct pair and be refused when one relabelled field is altered.
4. **MINOR-C / HQ-A: the attempt count.**
   - Write an **attempt journal** in the provenance directory: one line per send, flushed **before** the request leaves (decision ID, attempt number, timestamp; no prompt text, no credentials).
   - The cumulative cap counts the journal, under the store lock. Unreadable journal: fail closed.
   - A failed or faulted run still leaves its journal lines.
   - **Tests:** attempts from a crashed run count; a faulted call counts; going over the cap is refused.
   - **ER.md §14.8, the gate record:** the human records the Bedrock usage after the run: the CloudWatch `AWS/Bedrock` metrics `Invocations`, `InputTokenCount` and `OutputTokenCount` for the model and Region over the run window, the journal count, and the cost from Billing or Cost Explorer once it appears. State that the local cap is a safeguard, not a spending guarantee.
5. **NIT-1.** `CompatibilityHarness` refuses an output path with a `labels` segment (any case) or inside the repository. **Test** if cheap.
6. **NIT-3.** A targeted LLM-path decision may differ from the base only in the fields `toDecision` writes. **Test:** a change to any other field is refused.
7. **The labeling protocol is final (H24 A1–A11).** Edit `gold-set/queue/LABELING.md`:
   - remove every "PROPOSED, PENDING HUMAN DECISION" marker for rules A1–A11 and state they were approved by the human (H24, 2026-11-19);
   - section 3: drop the `preprint-rule-proposed` note requirement (A5);
   - section 7: the manifest format is final (A7);
   - add the hand-out hash rule (A8): before labeling, the human records the sha256 of the queue's `sealed/queue-manifest.json` in the gate record;
   - add the threats-to-validity and work-cell limitations (A10, A11), to be stated in the evaluation report.
   - Make the matching ER.md updates. Do not change protocol substance beyond A1–A11.

## Rules

- **No labels.** Never create, read or write any `gold-set/labels/` path, or anything in the private queue root.
- **Tests inject the client;** never `fromEnv`.
- **Do not change** stable-ID formulas, the queue selection, thresholds, scoring policy, or any output schema that Phase 6 reads (resolved researchers, works, authorships, `cluster-report.json`), except for additive fields in `inputs.compatibility`.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools. Outputs go to the scratchpad.
- **Budget: 50 minutes of editing, hard.** Run `date` at the start and after every 3 edits. If time runs short, finish items in this order: 1, 4, 7, 2, 6, 3, 5. Return a partial report rather than overrun.
- **Validation:** `sbt -batch "entityResolution/test" > <scratchpad>/er-g3-test.log 2>&1; echo "sbt exit=$?"`, at most twice. Do NOT run the full check.
- **Off limits:** core; build; staging or committing; `pkill`; `timeout`.
- **Guard blocks:** report them verbatim and never retry.
- **Scratchpad:** `<scratchpad>`.

## Report

The §7 contract, plus:
- an item table with the status and test names for each item;
- the v3 recompute design and exactly which stable IDs can change;
- the journal format;
- the real-data or synthetic pass-path evidence;
- the updated ER.md §14.8 command and gate-record checklist;
- the test result line;
- every `date` reading.
