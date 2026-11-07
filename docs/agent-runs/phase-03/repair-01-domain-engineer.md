# Repair 01: domain-engineer, Phase 3 dispatch 06 (as returned, condensed; unverified until the orchestrator's §8.2 check)

STATUS: COMPLETE. OWNER: domain-engineer. WORK ORDER: `repair-work-order-domain-engineer-01.md` (review 01 findings M1, M2/M3, M4, L6, L7, L8, L9, N2, N4, N5), in modules/core/** only.

## Findings

- **M1 FIXED.** New `SourceRecordIds` with one normal form per source (CONTRACTS.md §2.1). am1, wf1, vnf1, inf1 and tpf1 normalize first and hash only the normal form. Validation rejects a non-normalized `sourceRecordId` or `sourceRecordIds` entry with `... is not in normalized form (expected '...')`. md1 accepts only ScholarChain stable IDs. Tests: OpenAlex URL form and lower case, DOI case, the doi.org URL and `doi:` form, the ORCID URL form.
- **M2/M3 FIXED.** Label pattern `^[A-Za-z0-9][A-Za-z0-9._-]*$`. Derived records use `run-<uuid>` (`RunIds.snapshotLabel`), and every SCHOLARCHAIN snapshot must have that form. `StorageConfig.prefix` returns `Either` and rejects bad labels; `runPrefix` added. A test checks that no raw, curated or derived prefix has `:` in any segment, and that labels with `:` are rejected.
- **M4 FIXED.** `consolidate` checks every candidate with `Pairs.check` and reports (B, A) and self-pairs by index, never swapping or grouping them. `toEdge` checks the pair and the window (bounds inclusive) and runs the CoauthorEdge validator on its result. Tests: (B, A), self-pair, out-of-window, and a 100-case generated property that every `Right` validates.
- **L6 FIXED.** `StableIds.sourceEvidenceError` is the single rule for both `graphEdge` and the GraphEdge validator. COAUTHORED_WITH `supportingWorkIds` is parsed (valid work IDs, sorted, distinct, single-space separated). The count must equal `jointPublicationCount`; fewer IDs require `supportingWorksRef`; more IDs are an error. `supportingWorksRef` must be an absolute URI.
- **L7 FIXED (rule needs human sign-off, §4.4).** `CoauthorPairCandidate` gains `undatedWorkIds`, and `firstYear`/`lastYear` become `Option[Int]`. `CoauthorEdge` and `ResearcherMetrics` gain `excludedUndatedWorkCount`. Undated works are excluded from windowed edges and counted. A pair with only undated works gets no edge: `toEdge` returns an error with the count, and the candidate keeps the work IDs.
- **L8 FIXED.** Any field-set change bumps that record's schemaVersion, and readers never default a missing key (§9.1). `contracts/v1/field-sets.json` pins every v1 key set. Tests: a v2 record is rejected by a v1 reader; a missing Option key is a read error.
- **L9 FIXED (documentation, §3.6).** The rank-0 PID comes only from DBLP person records, linked by entity resolution with an md1 MatchDecision as evidence. Publication mentions carry no PID. Stability consequences stated.
- **N2 FIXED.** `src/test/python/stable_id_vectors.py` (stdlib only, independent of project code) writes `src/test/resources/stable-ids/vectors-v1.json` (24 vectors). `StableIdVectorSuite` checks them and requires a vector for every hashed kind. The vacuous `AnyNodeKinds.nonEmpty` is replaced by an exact kind-set assertion.
- **N4 FIXED.** COAUTHOR_EDGE evidence paths are exactly two endpoints, hashed in canonical order; a stored reversed path is rejected. GRAPH_PATH stays ordered by design (§3.5). Both are tested.
- **N5 FIXED.** `compareUtf8` compares NFC forms, and `sortedDistinct` NFC-normalizes. Tested with an e+U+0301 / U+00E9 pair.

## Files

Created: `ids/SourceRecordIds.scala`, `StableIdVectorSuite.scala`, `src/test/python/stable_id_vectors.py`, `resources/stable-ids/vectors-v1.json`, `contracts/v1/field-sets.json`, `contracts/v1/negative/snapshot-with-colon.json`, `contracts/v1/negative/non-normalized-source-record-id.json`. A temporary `TmpGenSuite.scala` was created, run once and deleted.

Modified: `CONTRACTS.md` (§§1-10 updated; §2.1, §4.4, §9.1 and the §11 change log added); `IdEncoding`, `RunIds`, `StableIds`, `Records`, `PairConsolidation`, `Validation`, `ScholarChainConfig`; test suites `Samples`, `StableIdSuite`, `PairSuite`, `ValidationSuite`, `ConfigSuite`, `ContractSuite`, `JsonSuite`; all 21 positive and 7 existing negative fixtures (regenerated).

## Commands (as reported)

- `sbt -batch core/compile`: exit 0.
- `python3 -I modules/core/src/test/python/stable_id_vectors.py ...`: exit 0, 24 vectors; the sr1 value equals the previous frozen Scala value.
- `sbt -batch "core/testOnly scholarchain.core.TmpGenSuite"`: compile failure (unused import), then exit 0.
- `sbt -batch core/test`: exit 1, 166/167 (an invalid DOI with a space in the test input; fixed).
- `sbt -batch core/scalafmtAll`: exit 0.
- **Guard block:** a Bash Python heredoc editing `modules/core/CONTRACTS.md` was blocked: "Bash command could write, move, or delete .claude/.last-test-run". The agent did not retry in Bash; it made the same edits with the Edit tool on its own file. The Edit tool is the per-path-fenced, authorized route. Recorded as a possible guard over-block for factory-engineer.
- `sbt -batch check`: exit 0, with no lock or "inputs changed" errors.

## Test results (as reported)

ConfigSuite 18, ContractSuite 34, ValidationSuite 27, JsonSuite 14, PairSuite 17, StableIdSuite 31, StableIdVectorSuite 26. `Passed: Total 167, Failed 0, Errors 0, Passed 167`. `markTestRun: wrote .claude/.last-test-run (inputs-sha256=9f4e26edd9efa2660e098f4574720ef79c55c22362702474043e8f4c296e6422 over 138 relevant files)`.

## Changed formulas, values and wire shapes

- No change to any encoding, tag or field order. Unchanged values: sr1, ce1, ge1, ch1, the text hash, and am1 for DBLP keys.
- Behaviour changes: am1, wf1, vnf1, inf1 and tpf1 hash the normalized ID; DBLP URL forms, SEMANTIC_SCHOLAR and OPENCITATIONS IDs are rejected; md1 requires stable IDs; ev1 canonicalizes COAUTHOR_EDGE paths; pair order is NFC-based.
- Changed frozen values: wf1 vector (CROSSREF, `10.5555/12345678`) = `wf1:800650a7ff7b13c89f316a17fdd767a7fc1e41ff8f0dabeeff1dacc3d4936985`; the ev1, eb1 and an1 sample IDs (derived URI now uses `snapshot=run-<uuid>`).
- Changed wire shapes: CoauthorPairCandidate (`undatedWorkIds`; nullable `firstYear`/`lastYear`); CoauthorEdge and ResearcherMetrics (`excludedUndatedWorkCount`); RunManifest provenance `sourceRecordIds` are `ds1:` IDs; derived and runtime snapshots and SCHOLARCHAIN `upstreamSnapshots` are `run-<uuid>`. Schema version stays 1 under the pre-acceptance exception (§9.1).

## Risks and sign-off (as reported)

Risks: fixtures and field-sets.json were generated from code and then frozen (the Python vectors are independent); `excludedUndatedWorkCount` must be populated by Spark; alignment with the dataset side was not checked by this agent; the cause of the guard block is unexplained. Human sign-off: CONTRACTS.md §10 items 1-10. New in this repair: 5 (snapshot labels, `run-<uuid>`, ds1 in RunManifest), 6 (normalized forms, normalize-first), 7 (undated works), 8 (sr1 rank-0 anchor), 9 (evidence direction), 10 (NFC order, change policy).
