# Re-review R-ER-G3-2 of ER-G4 (code-reviewer, read-only), 2026-11-19

Archived by the orchestrator from the reviewer's hand-back. This is an AI verdict, not human acceptance.

**Verdict: APPROVE.** MAJOR-1 and MINOR-1/2/3 are fixed. Two new MINOR findings; neither blocks the live run or Phase 5.

The reviewer relied on the orchestrator's check: exit 0, ER 634, marker `40388706…1a85`.

## Verified

1. **MAJOR-1.**
   - `recomputeUnsafe` reproduces the base run before anything else is read or compared (Compatibility.scala:679-689). It uses the base run ID and the base `arg.decided-at`, and a missing value is a refusal.
   - The comparison is exact: resolved decisions against the sha-checked sealed base, entity lines, and `cluster-report.json` built with the same `ClusterReport.json` call ResolveRun uses.
   - Tested: a hand-edited base, researcher drift and cluster-report drift are each refused; the unedited base passes.
2. **MINOR-1.** The trigger is the manifest declaration. All five outputs must be declared and readable, and the adjudicated cluster report is compared. Tested.
3. **MINOR-2.** The journal attempts are pinned as 1 then 2.
4. **MINOR-3.** In `Analyses.Threats`, A4 is no longer PROPOSED, and A10 and A11 are now keys. Tested, and ER.md §16.10 is updated.
5. **The live guards are not weakened.** `liveFlagRefusal` is checked in both `parseArgs` and `run`, and the cap is intact.

## Findings (non-blocking)

- **MINOR-N1.** The v2 path skips base reproduction and the entity-output comparison when **both** run manifests have their unsealed `output.*` declarations removed **and** every change is a targeted LLM change or a fallback.
  - This needs a deliberate edit of two manifests, not code drift, and nothing can be credited as cluster-caused on this path.
  - Fix: trigger the recompute also when any cluster-stage file is present.
- **MINOR-N2.** The full v3 harness, with the sealed queue, has not been run on real data; only `--reproduce` was. It fails closed, so a real evaluation would surface any problem as a refusal.

## Orchestrator disposition

ER-G3 and ER-G4 are accepted at the AI level.
- **MINOR-N1** is deferred to the next entity-resolution order, if there is one. It does not block: exploiting it means hand-tampering two manifests in a single-operator environment, where the run directories are produced by the human's own command.
- **MINOR-N2** is satisfied by the post-live EvaluateRun, which runs the full v3 check on real data and fails closed.

No further review loop.
