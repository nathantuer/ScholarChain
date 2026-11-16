# Work orders R11b-1, R11b-2 and R12b: code-reviewer continuation reviews (human decision 2026-11-13, "Narrow + 90 min")

**Read-only.** Three code-reviewer instances run in parallel (no editing agent runs; the test marker is current at `128d8bd5…2a8738`). **Budget: 90 minutes each, hard; write the report at 80 minutes with whatever is checked**, including a coverage table. Do not repeat checks already reported as passed in `review-R11-code-reviewer.md` / `review-R12-code-reviewer.md`; read those first. Do not re-report their findings unless you have new evidence.

## R11b-1: CD1 additivity and tests

Inputs: `review-R11-code-reviewer.md`, `CD1-report-and-verification.md`, `decision-package-D1.md`.
1. **Additivity (R11 check 3):** no existing ID formula, record, field, frozen example, validator behaviour or `vectors-v1.json` changed; existing tests not weakened. Use `git`-free evidence: compare the CONTRACTS.md change log (§11.10) and the frozen files under `modules/core/src/test/resources/contracts/v1/` against what `ContractSuite` pins; read `Validation.scala` around every pre-existing validator CD1 touched (the agent says only imports and new validators were added).
2. **Tests and fixtures (R11 check 6):** the four new suites, `ContractSuite`, `HadoopConfigSuite`, `Phase4Samples`, `Contracts`, the 4 positive and 15 negative fixtures, the 4 `field-sets.json` entries; every validation rule has a failing case with an asserted message; recompute (by reading the formula and code) that fixture `sw1:`/`am1:` values are produced by `StableIds` rather than hard-coded independently.

## R11b-2: CD1 remaining conformance

Inputs: as R11b-1.
1. F1 absent (no `src1:orcid:`, `MatchCandidateKind` unchanged) and no group or conflict type anywhere in core.
2. Interpretation 1: does RECORD_ID-per-source namespace agree with `SourceRecordIds` (§2.1) for every source, especially arXiv (versions) and the OpenAlex ID form?
3. Keys: `exactIdentifierPartitionOfKey` edge cases; R11-MINOR-2 (contiguity): can any normalized value under any namespace contain a character at or below 0x20 (`ExternalIds.normalize`)?
4. Contract text: CONTRACTS.md §1, §5.3, §5.8-§5.11, §6.2, §7.1, §8.1, §9, §10.2, §11.10 consistent with code; error messages match.

## R12b: DS1 and HX1 remaining checks

Inputs: `review-R12-code-reviewer.md`, `DS1-report-and-verification.md`, `work-order-DS1-dataset-engineer.md`, `work-order-HX1-hadoop-engineer.md`.
1. **R12 check 5:** `datasets/dataset-manifest.yaml`, every changed sidecar and its checksum, `make_phase4_fixtures.py`, `make_synthetic_samples.py`, `test_phase4_fixtures.py`, the four schema docs; synthetic labelling; by reading the generators, would they reproduce the committed bytes?
2. **HX1 against the old text:** `SourceNormalizerSuite.scala` and `SourcePipelineSuite.scala` are untracked, so there is no git baseline. Use the DS1 failure log `<scratchpad>/sbt-check-ds1.log` (old expected values) and `PD3-report-and-verification.md` / earlier reports to confirm no assertion was removed or loosened beyond the new records.

Output (each): verdict APPROVE / REQUEST-CHANGES / BLOCKED-ON for its scope; findings BLOCKER / MAJOR / MINOR / NIT with `file:line` and owner; coverage table; the `docs/agents.md` §7 contract.
