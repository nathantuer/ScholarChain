# Work order ER-C2: entity-resolution-engineer, resolved works, authorships with the F9 check, runner integration

**Authorized by the human 2026-11-15** (`prompt.md` §2, §4 "ER-C"; H4, H11, H15). Owner: entity-resolution-engineer, the only editing agent running. It runs after ER-C1 has been verified and reviewed.

## Rules

The ER-C1 rules apply: the 60-minute hard budget, stop editing at 40 minutes, Edit and Write only, no core contract change, no network or AWS, and early test runs.

## Read first

- `ER.md`, as updated by ER-C1.
- The ER-C1 report and its review.
- `CONTRACTS.md`:
  - 296: `w1` precedence;
  - 671-688: supersession of linked AuthorMentions;
  - 1123-1140: citing an attached PID.
- `Records.scala:109-138`.
- `docs/agent-runs/phase-03/human-gate.md:79` (F9 and O8).
- `decision-packages.md` DP-4.

## Deliverables

1. **Resolved works:**
   - A deterministic mapping from each `sw1:` to its cluster's representative work ID, chosen by the `w1:` precedence `doi > arxiv > dblp > openalex` (CONTRACTS:296) and documented as entity-resolution policy.
   - Core has no merged-work record. Write an entity-resolution-owned file under the O5 layout: `resolved-works.jsonl.gz`, with a documented schema and a `schemaVersion`. Do not invent a core record; it is DP-4 evidence.
2. **Authorships** (`AuthorshipRecord` v1, `au1:`):
   - One per (work, mention, researcher).
   - `matchDecisionId` cites the decision that linked the mention, where there is one.
   - **F9 check (H11):** a validator rejects any authorship or record whose cited `md1:` does not concern it — the decision's source or target must be the mention or a member of its cluster. It also rejects an authorship whose researcher or work ID is not produced in the same run.
3. **Runner integration:** `ResolveRun` writes:
   - the canonical researchers (`canonical-researchers/`);
   - `resolved-works`;
   - the authorships;
   - the pairwise decisions after cluster-conflict rewriting;
   - a cluster report: a cluster-size histogram, refused edges by reason, and singleton counts.

   All of these use the O5 layout, are atomic, and get `_SUCCESS` files. The manifest lists the new outputs and policy versions.
4. **Real runs:**
   - Re-run on HP5 run A twice, with new output roots `<scratchpad>/p5-er-run-e` and `-f`.
   - The outputs must be byte-identical, except the documented manifest fields.
   - Report the counts, and the decision changes caused by cluster-conflict rewriting compared with part sha256 `16391204…d5c3`.
5. **R-ER-C1-2 carry-overs (amended 2026-11-17):**
   - **N-MINOR-1 (O12):** rewrite to UNRESOLVED (`CLUSTER_LINK_UNCHECKED`) every DB-M1 decision whose cited link has a side outside the universe, and report the `outsideUniverse` counts.
   - **N-MINOR-2:** rename the misleading test.
   - **N-MINOR-3:** add a direct `WorkSlot(k, None)` test, or document that the branch is unreachable.
   - **N-NIT-1, N-NIT-2, N-NIT-4 and N-NIT-5:** list link-refused and link-unchecked rewrites in `ClusterResult`, and report differing decision copies in the cluster report.
   - **N-NIT-3:** test duplicate mention and work records.
   - **NIT-3 (R-ER-C1):** compare the HP5 part file with sha256 `16391204…d5c3`. Because of the cluster-stage rewrites, report separately:
     - the pairwise decisions before the cluster stage, which must be unchanged;
     - the final decisions.
   - **DP-5 collision on the real run (O12):** do not work around it. Write a diagnostic to `<scratchpad>/er-c2-collisions.json`: the count, the colliding IDs, the cluster sizes, and why each pair was not joined. Then return **BLOCKED-ON DP-5** with the counts. The synthetic-data deliverables and tests still count as done.
6. **ER.md:** the cluster policy, the conflict rules, the ID rules, the use of X3 states, the F9 check, and the output schemas.

## Tests (at least 15 new)

- Invalid authorship references are rejected (F9).
- Every output record passes the core validator.
- The determinism of the whole output tree.
- The `w1` representative choice.
- An end-to-end runner test on a synthetic tree.

## Validate

1. `sbt -batch "entityResolution/test"`.
2. The two real runs and the comparison.
3. Run once:

   ```
   sbt -batch check > <scratchpad>/er-c2-check.log 2>&1; echo "sbt exit=$?"
   ```

## Report

The §7 report contract, plus:
- the cluster statistics from the real run;
- the refused edges;
- the test counts;
- the check result;
- the DP-4 points.
