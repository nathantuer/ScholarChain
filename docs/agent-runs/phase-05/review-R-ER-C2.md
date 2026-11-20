# Review R-ER-C2 (code-reviewer, read-only, synthetic scope), 2026-11-17

**Verdict: REQUEST-CHANGES.** 0 BLOCKER, 3 MAJOR, 4 MINOR, 5 NIT. This is an AI verdict, not human acceptance.

## Verified correct

- **au1 formula:** matches core and is validated.
- **Linking decision:** "the first applied edge with the mention as a side" is exactly the edge that merged the mention into its cluster.
- **Singletons:** handled as documented.
- **w1 representative:** follows CONTRACTS:296 order (doi > arxiv > dblp > openalex). Ignoring `WorkRecord.doi` loses nothing.
- **Output write:** atomic, with `_SUCCESS` everywhere.
- **Collisions:** produce no partial output.
- **Manifest:** lists all 9 outputs and 10 policy versions.
- **Decision files:** `match-decisions` (pre-cluster) and `resolved-decisions` (post-cluster) are consistent.
- **Other checks:**
  - the diagnostic is deterministic;
  - O12 is done;
  - all carry-overs are done except NIT-3, which waits for DP-5;
  - the formulas are unchanged.

## Findings (owner: entity-resolution-engineer)

### MAJOR

- **MAJOR-1:** F9 is not applied to the decision outputs. DB-M1 decisions and the link-refused and link-unchecked rewrites cite `md1:` links, but neither decision file is checked for whether those links exist in this run and concern the decision (Resolved.scala:326-337; ResolveRun.scala:256).
- **MAJOR-2:** the runner's collision branch has no test. Nothing checks that it exits 1, leaves no directory, and writes the diagnostic's bytes identically on a rerun. The `r1:orcid` collision case and the "decisions between clusters" branch are untested too.
- **MAJOR-3:** a resolvedWorkId shared by two work clusters is neither detected nor reported (Resolved.scala:118-154). It is the work-level counterpart of DP-5, and Phase 6's work-ID union would silently merge what the cluster check refused.

### MINOR

- **MINOR-1:** F9 on authorships is weaker than it should be:
  - a cited decision only has to touch any cluster member;
  - the decision does not have to be ACCEPTED;
  - the workId is not checked against the authorship's own `sw1:`.
- **MINOR-2:** the diagnostic file:
  - it is written non-atomically and is not write-once;
  - a stale copy can sit beside a later successful run;
  - it has no runId, policy digest or code version;
  - its zero values were never computed.
- **MINOR-3:** ER.md:1229 says Phase 6 reads `resolved-decisions`. That contradicts O5 and DP-4.
- **MINOR-4:** the end-to-end and determinism tests use a fixture that produces only singletons. These are also untested:
  - the representative work ID in a merged work cluster;
  - choosing the linking decision in a cluster of 3 or more;
  - authorship validation in the "every output" test;
  - an F9 error making the run fail.

### NIT

- **NIT-1:** the ResolveRun header still lists only the ER-B2 outputs.
- **NIT-2:** `ResolvedWorks.errors` has gaps.
- **NIT-3:** duplicate authorships are dropped silently instead of failing.
- **NIT-4:** authorship `upstreamSnapshots` are not sorted.
- **NIT-5:** `ids.drop(0)`.

## Policy questions

- **P1:** authorship confidence. A clustered mention gets its edge's confidence; a singleton gets 1.0.
- **P2:** the representative-DOI tie-break picks the byte-smallest DOI, which may be the preprint's.
- **P3:** a shared resolvedWorkId: fail, report, or merge?
- **P4:** how strict should F9 be?
- **P5 (DP-4):**
  - Phase 6 inputs;
  - remapping MentionPair work IDs;
  - names of ER-owned files;
  - where the diagnostic goes.
