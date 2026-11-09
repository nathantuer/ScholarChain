# Package A review (code-reviewer, read-only): condensed

**Verdict: APPROVE.** No BLOCKER and no MAJOR findings; 5 MINOR and 8 NIT. The reviewer attached two conditions:
- (a) a fresh §8.2 check with the exit status observed;
- (b) the G2 human sign-off on CONTRACTS §10.2, P4-a to P4-i. This APPROVE is a code review, not a sign-off on the ID formulas.

Each area below was checked with file:line evidence (full report in the session transcript):
- **Contracts:** additivity; sw1, mp1 and mc1 checked against independent Python vectors; pairs never swapped; expand gives n(n−1)/2; consolidate merges only provenance; MatchCandidate has no decision fields; normalization uses Locale.ROOT and NFC.
- **Build:** DatasetChecks fails closed; the test marker is written only after the Python checks pass.
- **Datasets:** fixture counts recomputed by hand, all consistent; the F1 v2 parser cannot be bypassed; the Semantic Scholar formats are honestly marked unverified.
- **Ownership:** each package stayed within its owner's paths.

## Findings and routing

| ID | Severity | Owner | Finding | Route |
|---|---|---|---|---|
| m1 | MINOR | domain-engineer | `BlockingKeys.titlePrefix` can emit `title-prefix<n>-v1:` with an empty value, for example a title made only of combining marks (TextNormalization.scala:277-288) | A4 repair |
| m2 | MINOR | domain-engineer | `AbstractRefs.inputError` accepts `..` segments, so `file:///in/../etc/x` counts as being under `file:///in` (AbstractRefs.scala:89-98, 168-171) | A4 repair |
| m3 | MINOR | orchestrator | The §8.2 exit status was inferred | **Closed:** rerun below, exit 0 observed |
| m4 | MINOR | orchestrator | The archived A1 evidence is a summary only; the spike code and its output are not archived | Accepted. The real jobs in package B are the proof (P4-7 gate) |
| m5 | MINOR | factory-engineer (constitutional) | §8.1 leaves `*.md` out of the test-marker hash, but test_phase4_fixtures.py checks phase4-fixtures.md byte for byte | Human decision: add `datasets/**/*.md` to the hash (amendment, G1) or accept as a residual risk |
| n1 | NIT | build-engineer | `python3 -B -c/-m` puts the repository root first on sys.path, so a planted yaml.py could shadow PyYAML. Consider `-P` | Build micro-task |
| n2 | NIT | build-engineer | `OK (skipped=N)` counts as a pass | Build micro-task |
| n3 | NIT | domain-engineer | The OpenAlex field is written `/abstract_inverted_index` in CONTRACTS.md:607 but `abstract_inverted_index` in AbstractRefs.scala:28 | A4 repair |
| n4 | NIT | domain-engineer | No test runs normalization under a non-ROOT default locale (for example `tr`) | A4 repair |
| n5 | NIT | domain-engineer | Feature names are not checked against reserved names such as score and decision (P4-2 boundary) | A4 repair |
| n6 | NIT | dataset-engineer | The approval history check uses `git log HEAD -- path` without `--full-history` | Later dataset micro-task |
| n7 | NIT | human | An approval dated today is accepted; the work order said "a real past date" | Human decision |
| n8 | NIT | dataset-engineer | phase4-fixtures.md says "about 215 KB" (216,599 B) | Later dataset micro-task |

**Risks flagged for package B:**
- DupConflict24 (duplicate keys with different content) collides on sw1 and am1. hadoop-engineer must define and document the duplicate policy.
- No `dblp.dtd` is in the repository, so the parser needs its own entity table.
- The JDK's Unicode tables determine normalization results.

## Orchestrator §8.2 re-verification (closes m3)

`sbt -batch check > scratchpad/check-A.log 2>&1; echo "sbt exit=$?"` gave **`sbt exit=0`**:
- `datasetManifestValidation: OK (exit 0)`
- core `Passed: Total 289`; tests `Passed: Total 16`
- `datasetPythonTests: OK: Ran 275 Python tests (exit 0)`
- `markTestRun: wrote .claude/.last-test-run (inputs-sha256=7ff12188a521ab666e4a6a640849af072688149ba677492520aa71b0a805526b over 202 relevant files)`

**Package A1-A3: accepted at review level.** The G2 and G1 items remain human decisions.
