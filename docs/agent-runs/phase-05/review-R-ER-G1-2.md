# Re-review R-ER-G1-2 of ER-G2 (code-reviewer, read-only), 2026-11-19

Archived by the orchestrator from the reviewer's hand-back. This is an AI verdict, not human acceptance.

**Verdict: APPROVE.** 3 MINOR, 3 NIT; none blocks Phase 5.

The reviewer relied on the orchestrator's check: exit 0, ER 620, marker `58e2a7f7…4ef6`. It also read `harness.log`.

## Verified

1. **The fixes, each tested.**
   - MINOR-1: `isFallback` rebuilds `keepUnresolved` exactly, and covers targeted pairs only.
   - HQ1: a same run ID is refused, and the base-run record must match exactly.
   - HQ2: missing flags give exit 2.
   - HQ3: the cap is checked before the client is built, and fails closed when unreadable.
   - HQ4: the list must equal the recomputed selection.
   - NIT-1/2/3 are done. The `retryOnConnectionFailure(false)` finding rests on the owner's `javap`.
2. **v2 is still fail-closed.**
   - The set-aside fields are relabelled deterministically, not ignored, and decisions must then match their full JSON.
   - Untargeted changes, dropped, added or duplicated decisions, a different `md1:` set and swapped keys are all refused.
   - "Targeted" is decided from the base run.
3. **No security regression.** There is no `fromEnv` or `getenv`, there is a single live builder, and tests inject the client.
4. **Scope.** The harness is test-scope only, and the scope is clean.

## Findings (block Phase 5: no; relevant only before a live run)

- **MINOR-A.** A `fake` run whose manifest is relabelled `replay` passes v2. The `fake-` model ID is recorded but not checked (`Compatibility.scala:195-200, 292`; `harness.log:29-30`). Hardening: refuse a `fake-` model ID or `modelVersion`.
- **MINOR-B.** No automated test runs `Compatibility.check` across a real run-ID relabelling, because the synthetic IDs are not formula IDs. That path is shown only by the manual harness.
- **MINOR-C.** The cumulative cap can undercount:
  - faulted calls are not recorded;
  - a failed run loses its `live-usage`;
  - byte-identical cache lines are de-duplicated;
  - the count is read without the store lock.
  
  Each run is still capped at `max-calls`. Options: an attempt journal written before each send, or the human tallies Bedrock metrics in the gate record.
- **NIT-1.** `CompatibilityHarness` writes to any new path: no `labels` refusal and no repository refusal.
- **NIT-2.** A detached doc comment in `BedrockAdjudicator.scala:167-179`.
- **NIT-3.** A targeted LLM-path decision may differ in any field. Possible hardening: limit it to the fields `toDecision` writes.

## Human questions

- **HQ-A.** Accept the MINOR-C undercount for L1? How are attempts in failed runs recorded?
- **HQ-B.** An LLM ACCEPT whose cluster rewrite changes another pair makes the live run unevaluable (ER.md:2119-2120), after up to 40 billed calls. Accept this, or extend the rule to cluster-derived changes first?
- **HQ-C.** Is the synthetic replay-copy pass evidence enough? Under MINOR-A hardening it would be refused, so a different synthetic copy would be needed.

## Orchestrator disposition

Offline preparation is complete at the AI level. MINOR-A/B/C, NIT-1/3 and the HQ-B decision are bundled into one pre-live order (ER-G3). It runs only if the human approves the live run, so no further loop happens now.
