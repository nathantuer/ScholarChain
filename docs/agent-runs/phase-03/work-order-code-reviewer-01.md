# Work order: code-reviewer, Phase 3 dispatch 04 (independent review)

**Owner:** code-reviewer. **Level:** L0, read-only. Do not modify any file.

## Scope (the uncommitted Phase 3 change set against HEAD `7207c1e`)

- `build.sbt` and `project/Versions.scala` (build-engineer: com.typesafe:config 1.4.9 added to `core`)
- `modules/core/**` (domain-engineer: records, enums, stable IDs, validation, JSON, config, `CONTRACTS.md`, tests, frozen contracts)
- `datasets/**` (dataset-engineer: manifest, scripts, samples, schemas, tests)

Authoritative requirements: README Phase 3 (lines 1051-1105), "Dataset portfolio", "Dataset manifest", "Entity linkage policy", "Core data model" and "Research graph model" (lines 435-668); `CLAUDE.md`; `docs/agents.md`; the Phase 3 prompt `docs/agent-runs/phase-03/prompt.md` §5-§8; the shared contract `docs/agent-runs/phase-03/shared-contract.md`; the work orders `work-order-*-01.md` in the same directory.

Form your own judgment from the code and data. The agent reports (`agent-report-0*.md`) are claims to check, not evidence.

## What to inspect

1. **Correctness:** stable-ID functions (encoding unambiguity, NFC, version tags, validators), pair canonicalization and consolidation, validation rules, the JSON codecs and canonical rendering, and the config loader and its precedence.
2. **README conformance:** every required record, enum and field (or a documented replacement); the six stable-ID principles (README lines 1089-1096) followed exactly; the MatchDecision fields (README lines 539-550); COAUTHORED_WITH properties (line 664); time windows.
3. **Provenance:** every record carries provenance, or has a documented, adequate trace.
4. **Tests:** are they meaningful, and what is missing? Check the coverage list in prompt §8. Note any test that cannot fail, or that only restates the implementation.
5. **Schema compatibility:** do the dataset schema notes and samples agree with the shared contract and with core (source keys, namespaces, identifier normalization, snapshot label syntax `^[A-Za-z0-9][A-Za-z0-9._:-]*$`, Provenance S4 mapping)?
6. **Dataset metadata (gate item):** verify that no dataset license, identifier, snapshot, size, checksum or source is invented. Each `verified` value must cite evidence that supports it. Check that the samples marked `real` are consistent with their sidecars, and that synthetic records are labeled.
7. **Privacy and licensing:** are the real samples redistributable under the recorded license? Is personal data minimized? Are the ORCID samples synthetic?
8. **Script safety:** size and record limits, refusal of full or large retrievals without explicit flags and approval, idempotency, writes only under `datasets/`, no credentials or email in requests, clear handling of malformed input.
9. **Config hygiene:** no hardcoded bucket names, endpoints, thresholds, model IDs, account IDs, graph windows or bridge parameters in code or `reference.conf`; no secrets.
10. **Ownership:** every change is inside its owner's paths.
11. **Phase 3 gate (README lines 1098-1105):** say whether each gate item is met.

## Test evidence (orchestrator-observed; you cannot run commands)

`docs/agent-runs/phase-03/verification-integrated-01.md`: `sbt -batch check` exit 0, 114 Scala tests passed; `python3 -B -m unittest discover -s datasets/tests -v` exit 0, 100 tests OK; the manifest validator exit 0. Do not treat these as proof of anything the tests do not exercise.

## Report

Verdict: APPROVE, REQUEST-CHANGES or BLOCKED-ON. List findings ranked by severity (HIGH, MEDIUM, LOW, NIT), each with `file:line` evidence, a concrete failure scenario, and the owning agent (build-engineer, domain-engineer or dataset-engineer). Then list the gate items with met or not met, and any question that only the human can decide.
