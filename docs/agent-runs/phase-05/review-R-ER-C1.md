# Review R-ER-C1 (code-reviewer, read-only), 2026-11-17

**Verdict: REQUEST-CHANGES.** 2 BLOCKER, 4 MAJOR, 5 MINOR, 5 NIT. This is an AI verdict, not human acceptance.

## Findings (owner: entity-resolution-engineer)

### BLOCKER

**BLOCKER-1: two different researchers can get the same researcherId.**
- The anchor comes from the members' OpenAlex A IDs, and `build` never checks that researcherIds are unique (`CanonicalResearchers.scala:104-110, 153-173`).
- Example: two mentions share OpenAlex A100 but have different ORCIDs. The exact path gives CONFLICT, so they stay apart, yet both clusters get the same `sr1:`. Downstream they merge.
- A duplicated `r1:orcid:` is also possible, from two unjoined clusters with verified edges.
- No test covers this.

**BLOCKER-2: a member carrying two values bridges disjoint values.**
- The cluster check compares the union of each cluster's values only (`Clusters.scala:155, 225-231`).
- Example: m1 {X}, m2 {X, Y}, m3 {Y}. m1 and m3 end up in one cluster with ORCIDs X and Y, and no CONFLICT is written.
- This contradicts ER.md:265-266 and MINOR-R1.

### MAJOR

- **MAJOR-1:** a work edge the cluster check refused leaves the DB-M1 mention ACCEPTs that cite it standing (`Pipeline.scala:128-131`; `Clusters.run` at :347-350). These verified edges are applied first and merge people on name and position alone, while citing an `md1:` that is now a CONFLICT (an F9 inconsistency).
- **MAJOR-2:** whether a cluster gets `r1:` or `sr1:` depends on the edge order, and through it on the run ID. Only applied edges are considered, so a redundant verified exact ACCEPT is ignored (`CanonicalResearchers.scala:159, 33-37`).
- **MAJOR-3:** the same-work rule covers only one `sw1:` source record. It misses co-authors on DBLP P against OpenAlex P' and depends on the unverified source-work fallback.
- **MAJOR-4:** the tie-break on `decisionId` (`md1:`, which hashes the run ID) makes cluster membership and `sr1:` depend on the run. ER.md claims stability without disclosing this.

### MINOR

- **MINOR-1:** the "multi-valued" test has no multi-valued member; ER.md claims it is tested.
- **MINOR-2:** ER.md R5 (`policyVersion`) is not amended for rewritten decisions.
- **MINOR-3:** a rewritten CONFLICT keeps the exact-path rules and codes, and loses its probabilistic confidence.
- **MINOR-4:** tests are missing for MAJOR-2, BLOCKER-1 and MAJOR-1.
- **MINOR-5:** no test with duplicate input records.

### NIT

- **NIT-1:** duplicate decision copies are returned, and `build` picks the last.
- **NIT-2:** concatenating member lists is O(n²).
- **NIT-3:** the HP5 part-file comparison is still owed (ER-C2).
- **NIT-4:** the MINOR-N1 test does not simulate a failure to set the mode.
- **NIT-5:** provenance cites applied edges only.

## Verified correct

- The edge order matches the work order.
- With single-valued members there is no bridge of any chain length.
- K1 is checked both ways.
- Rewritten decisions validate, and `md1:` is consistent with CONTRACTS:309.
- The chained two-key test exists and runs the real pipeline.
- The `sr1:` formula excludes the DBLP PID.
- Every mention is in exactly one cluster.
- The carry-overs are done.

## Policy questions for the human

- **Q1:** keep `md1:` and the pairwise `policyVersion` on rewritten decisions?
- **Q2:** use a tie-break key that does not depend on the run?
- **Q3 (stable-ID formula; human sign-off):** what happens when an OpenAlex A ID or a verified ORCID appears in more than one unjoined cluster? Options: fall back to `am1:`, merge, or fail.
- **Q4:** list unverified ORCIDs in `externalIds`?
- **Q5:** what should a DB-M1 decision whose link was refused become?
- **Q6:** how far should the same-work rule reach?
- **Q7:** the DOI rule (the reviewer agrees with it).
