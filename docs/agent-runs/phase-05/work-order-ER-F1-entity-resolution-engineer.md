# Work order ER-F1: entity-resolution-engineer, DP-5 option (b) merge (synthetic only)

**Authority:** **H21** (`decision-register.md`). The human chose DP-5 option (b): merge records or clusters that share a verified identifier, while the existing conflict checks stay enforced. No merge happens when verified identifiers conflict. Provenance and determinism are preserved.

Owner: entity-resolution-engineer, the only editing agent running.

## Read first

- `decision-register.md`: H21, DP-5, O11, O13 and O14.
- ER-C2, ER-C2R and ER-C2R2 `*-report-and-verification.md`, and `review-R-ER-C2-3.md`. These cover the real-run collisions: 1 `r1:orcid` collision with two clusters of 3 mentions each, and 5 `w1:doi` record-work-ID collisions, which no candidate paired.
- ER.md §12 (clusters, IDs and the collision check, about lines 1040–1260).
- `cluster/CanonicalResearchers.scala`, `cluster/Clusters.scala`, the `resolve/` works code (`ResolvedWorks`), `ResolveRun.scala`, and their suites.

## Items

### 1. Merge on a shared verified identifier

- Where the collision check now fails the run, merge the colliding clusters into one. This covers:
  - **researcher:** the same `r1:` verified ORCID, or the same `sr1:` anchor;
  - **resolved work:** the same `resolvedWorkId`;
  - **record work:** the same record work ID.
- **"Verified" is defined by the module's existing rules** (ER.md §10.4 and §12.4: a verified ORCID edge; an identifier normalized by the exact-ID rules).
  - State the definition for each namespace in ER.md, marked PROPOSED.
  - An `sr1:` anchor is an OpenAlex author ID asserted by a source. Say plainly whether it counts as verified under the existing rules. If it does not, it does not merge (see the next point).
- **Conflict checks stay enforced.** The merged cluster must pass every existing check: at most one value per authoritative namespace, the co-author and F9 checks, and any other cluster-conflict rule.
  - If a merge would violate a check, or the shared identifier is not verified, do **not** merge.
  - In that case the run fails closed with the existing collision diagnostic, under a distinct message such as `RESEARCHER_ID_COLLISION_UNMERGEABLE`. The orchestrator reports it to the human as a blocker.
- **The stable-ID formula is unchanged.** Merged clusters get their ID from the existing formula, applied to the merged membership.
- **Provenance.**
  - A merge is not a pairwise decision. Record it explicitly: which clusters merged, the shared identifier and its namespace, and the rule (for example `er-cluster-v1:merge-shared-verified-id`).
  - Record it in the cluster outputs and in the run manifest or a merge diagnostic.
  - Pairwise decisions before the cluster stage must stay unchanged.
  - Keep the policy-version bookkeeping honest. If an output schema or version string must change, say so; do not change core.
- **Determinism.** Merge order and the outputs must not depend on input order. A rerun must give byte-identical output.

### 2. Tests (synthetic)

- An ORCID collision merges into one `r1:` cluster with recorded provenance.
- A DOI record-work-ID collision merges.
- A merge that would put two different verified ORCIDs, or two authoritative IDs in one namespace, into one cluster is **not** merged: the run exits 1 with the unmergeable diagnostic and no run directory.
- An unverified shared identifier is not merged.
- Shuffled input gives byte-identical output.
- The pairwise decisions are unchanged.
- Update the existing tests that pinned exit 1 for a mergeable collision, and list them in the report.

### 3. ER.md §12

Update §12 (collision handling → merge), stating the DP-5 decision (H21) and the remaining limits.

## Out of scope

- The real-data run and queue generation (that is ER-F2).
- Any change to scoring, thresholds, policy values, the pairwise pipeline, the evaluation harness or the queue generator.
- Core and CONTRACTS changes. **If option (b) cannot be done without a core change, stop and return BLOCKED-ON domain-engineer with the evidence.**

## Rules (H16 pattern)

- **No labels are created.** Never write any path under `gold-set/labels/`. Synthetic fixtures go only in temporary directories.
- **No real-data run in this order.** No network, AWS, live model calls, downloads or dependency changes.
- **Budget: 40 minutes of editing, hard.** Run `date` at the start and after every 3 edits. Stop at the limit and report unfinished items as not done.
- **Validation:** only `sbt -batch "entityResolution/test" > <scratchpad>/er-f1-test.log 2>&1; echo "sbt exit=$?"`, at most twice. Do NOT run the full check.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools only.
- **Off limits:** core; staging or committing; `pkill`; `timeout` wrappers.
- **Guard blocks:** report them verbatim and never retry. Keep globs, `.*` regex words, Markdown and the test-marker path out of Bash text.
- **Tool note:** the Edit and Write tools decode a typed backslash-u escape into the literal character. Use a code-point helper and hex spelling.
- **Pending human decisions stay open.** Mark interim choices PROPOSED.
- **Scratchpad:** `<scratchpad>`.

## Report

The §7 contract, plus:
- the "verified" definition for each namespace;
- the merge rule and its provenance fields;
- the unmergeable behaviour;
- the tests changed and added;
- the `entityResolution/test` result line;
- every `date` reading.
