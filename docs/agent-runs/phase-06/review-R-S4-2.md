# Review R-S4-2 (code-reviewer, 2026-11-21): REQUEST-CHANGES (0 MAJOR, 2 MINOR, 3 NIT)

Summary by the orchestrator.

**F1 (the R-S4 MAJOR): RESOLVED.**
- The self-vote is weighted by the heaviest incident edge, ties go to the smallest label, and there is no prefer-current rule.
- The update is synchronous; `converged` and `iterations` are recorded per window, and the cap is not a failure.
- The connected split runs over same-label edges through `ComponentsJob.propagate`, communities are named by their smallest member, and the split cap fails the run.
- No community can be disconnected, by construction.
- Cross-community edges and bridges use the split communities.
- **Every fixture was hand-checked and matches** (K2 weight 3; star; 3-path; K2,2; two cliques; the capped star splitting into 4 communities with 3 cross edges; Ann/Bob/Cat).
- The real-data counts reconcile: communities = label groups − groups split + parts.

**F3 to F8: RESOLVED.** Driver audit PASS. F2 (the core wording) is correctly left to C1C2R3.

**Remaining findings:**
1. **MINOR:** the new failure path "community split: … did not converge" has no test.
2. **MINOR:** `communities.splitIterations` is never asserted.
3. **NIT:** a wrong hand-check comment in a test.
4. **NIT:** `ComponentsOutput.release` is untested.
5. **NIT:** the plan reports are explained after `release()`, so they show the uncached form.

**S5 note:** after `release()`, the components and communities frames are no longer cached. Jobs 9 and 10 must be built before the release, or read the staged Parquet.

**Orchestrator ruling (O15):** the MAJOR that gated S5 (O14) is resolved. The remaining items are test and documentation only, so they become S5 Part 0, and the S5 review rechecks them.
