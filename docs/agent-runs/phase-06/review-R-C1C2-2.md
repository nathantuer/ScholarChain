# Review R-C1C2-2 (code-reviewer, 2026-11-21): re-review after C1C2R

Summary by the orchestrator. The reviewer's full report is in the session transcript.

**Verdicts:**
- (a) `pe1:` formula: **APPROVE**.
- (b) `ss1:` formula: **APPROVE**. This is the independent stable-ID review that G6-0 requires.
- (c) Contracts overall, for S1 to S5 to depend on: **APPROVE**, on condition that the orchestrator's §8.2 `sbt -batch check` exits 0.

**F1 to F13:** all RESOLVED, with file and line evidence.
- F4 matches the ruling exactly.
- F8 keeps the D6-3 definition word for word and adds only the limits.
- The Python vectors are still an independent reimplementation that imports no ScholarChain code.
- No pre-Phase-6 formula, field set, frozen example or vector changed, as far as can be checked without git.
- No other module calls the changed APIs.

**New findings:**
1. **MAJOR (process):** no C1C2R report or test evidence was archived when the review ran. The orchestrator closes this here: the agent's report is summarized in `progress-ledger.md` (`core/test` passed 470, downstream compile passed, Python script exit 0), and the orchestrator's §8.2 check is recorded there.
2. **MINOR:** the Neptune CSV text says `(single)` makes a reload replace the value. Replacement also needs the load parameter `updateSingleCardinalityProperties=TRUE` (reviewer's knowledge, unverified), and an empty cell cannot clear a stale value. Owner: domain-engineer (text). Phase 7 should be told.
3. **MINOR:** the F8 text says the validator enforces that the violation detail names the source records, but the validator only checks for the substring `authorCount`. Fix the text or the check.
4. **NIT:** the `IdKind.PathEvidence` and `IdKind.SemanticSummary` scaladocs still show the formulas from before the repair.
5. **NIT:** `ResolvedWorkYear` relies on upstream year validation (four-digit years); document that dependency.

**Risks noted:**
- Because `maxHops` is hashed, one FOUND path searched with H=3 and with H=6 gets two IDs, so S3 and Phase 9 must use one H.
- Uniqueness of the `CrossCommunityEdge` key must be enforced by Spark.

**Orchestrator ruling (O4):** findings 2 to 5 do not change anything Spark writes. They go into a short follow-up domain-engineer work order (C1C2R2) after Stage 1, so the critical path is not held up.
