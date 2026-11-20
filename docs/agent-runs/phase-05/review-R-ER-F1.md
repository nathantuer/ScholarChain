# Review R-ER-F1 (code-reviewer, read-only), 2026-11-18

Archived by the orchestrator from the reviewer's hand-back. This is an AI verdict, not human acceptance.

**Verdict: REQUEST-CHANGES.** 1 MAJOR (blocks Phase 5), 2 MINOR, 4 NIT.

The reviewer relied on the orchestrator's check: exit 0, ER 574, marker `c6b47701…6b9d`.

## MAJOR-1: a disputed shared identifier (a K1 conflict-group key) still counts as verified (blocks: yes)

- ER.md §5.1 (:282-283): an exact SAME is verified only with no conflict-group hit. A K1 group key makes every pair sharing it a CONFLICT (ER.md:268-271).
- `SharedIdMerge.verifiedWorkId` (`SharedIdMerge.scala:88-97`) and `VerifiedAnchorKinds` (`:100-101, 240-244`) ignore K1. The only K1 protection is `Clusters.violations` (`Clusters.scala:427-431`), and it fires only when both members of a forbidden pair are inside the union.
- **Example:** a {A100, O1}, b {A100}, and c {A100, O2} in another cluster. `openalex:A100` is a K1 key, yet {a} and {b} merge on `sr1:openalex:A100`. The work level has the same pattern.
- This breaks H21 ("no merge when verified identifiers conflict") and README:1242.
- **Orchestrator spot check:** `SharedIdMerge.scala:85-102` checks namespace and normalization only, and `ExactPolicy.scala:206` defines `groupKeys`, which the merge never uses. Confirmed.

## MINOR

- **MINOR-2:** no test covers transitive components of 3 or more clusters, or the rule that a component is refused as a whole.
- **MINOR-3:** no negative test for the every-carrier rule in a verified namespace (a `w1:doi:X` carried by a record without DOI X).

## NIT

- **NIT-4:** `resolveClusters` never asserts `unmergeable.isEmpty`. Fail-closed relies on the later collision check (`ResolveRun.scala:573-583`).
- **NIT-5:** the decision-level F9 check now sees merged work clusters. This is undocumented (`ResolveRun.scala:564-565`, `Resolved.scala:412-418`).
- **NIT-6:** ER.md §13.5 (:1384) omits `merges` and `unmergeable`. §13.3 (:1308-1310) mentions only "singleton" for a missing `matchDecisionId`.
- **NIT-7:** a detached scaladoc at `CanonicalResearchers.scala:64-78`.

## Verified

- The `r1:orcid` and `w1:` every-carrier definitions are correct.
- `violations` implements all of §12.3.
- Fail-closed holds: exit 1, the diagnostic, and no run directory.
- A component is refused as a whole.
- `idOf` matches §12.4.
- Running the work merge before the researcher merge is sound.
- Provenance is recorded in the cluster report and the manifest; pairwise decisions are unchanged.
- Determinism is tested.
- Nothing out of scope was found.

## Questions for the human (non-blocking; part of the labeling and policy package)

- **Q1:** Should an OpenAlex A ID count as verified with no verifying edge? H21 names it explicitly, but OpenAlex is known to conflate authors.
- **Q2:** Refuse a whole component (current), or allow a partial merge?
- **Q3:** Keep the `er-cluster-v1` label?
- **Q4:** Is merge provenance in the cluster report and manifest only, not in the records, acceptable?
- **Q5:** Should any CONFLICT or REJECTED pairwise decision between the clusters block a merge? ER-F1R blocks on CONFLICT, which follows H21's conflict condition. Blocking on REJECTED is left to the human.
