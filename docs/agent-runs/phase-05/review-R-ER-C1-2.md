# Re-review R-ER-C1-2 (code-reviewer, read-only), 2026-11-17

**Verdict: APPROVE.** ER-C1, as repaired by ER-C1R, may go to ER-C2. This is an AI verdict, not human acceptance.

- **BLOCKERs and MAJORs:** every one from R-ER-C1 is resolved and tested.
- **MINOR-1:** partly resolved (see N-MINOR-2).
- **NIT-2:** documented only.
- **NIT-3:** deferred to ER-C2.
- **Silent-merge hunt:** no path for consistent inputs. Any merged cluster holds at most one value per namespace (by induction). The co-author check holds transitively, the collision check covers every built record, and the order is independent of run and input.
- **Formulas:** the `sr1`/`r1` formulas are unchanged (CONTRACTS.md:321-332).
- **Additions beyond O11:** both are conservative:
  - (a) a member carrying two values stays a singleton;
  - (b) an unknown position counts as a co-author. This branch cannot currently be reached.

## New findings (owner: entity-resolution-engineer; carried into ER-C2)

### MINOR

- **N-MINOR-1:** a DB-M1 decision that cites a verified work link in `outsideUniverse` (an `sw1:` with no `WorkRecord`) stays ACCEPTED and becomes a researcher edge, although that link was never cluster-checked (`Clusters.scala:322, 469-476`).
- **N-MINOR-2:** the test name at `ClusterSuite.scala:425` claims the withdrawn overlap rule.
- **N-MINOR-3:** the unknown-position branch is untested and unreachable; ER.md:1100-1101 presents it as behaviour.

### NIT

- **N-NIT-1:** the "always redundant" wording.
- **N-NIT-2:** link-refused rewrites are not listed in `ClusterResult`.
- **N-NIT-3:** duplicate mention and work records are untested.
- **N-NIT-4:** "in any edge order" is claimed, but only three orders are tested.
- **N-NIT-5:** differing copies of one `decisionId` are reduced silently.

## Policy questions

- **P1 (DP-5 scope):** should one OpenAlex A ID or asserted ORCID appearing in an `r1:` cluster and an `sr1:` cluster count as a collision?
- **P2:** collisions on real data look likely, so ER-C2's real run may be BLOCKED-ON DP-5. Consider deciding DP-5 before it runs.
- **P3:** should multi-valued members stay singletons permanently?
- **P4:** should unverified ORCIDs appear in `externalIds`?
- **P5:** should a decision with a side outside the universe be rewritten, flagged, or fail the run?
