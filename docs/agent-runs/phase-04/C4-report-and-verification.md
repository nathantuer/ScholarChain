# C4 (hadoop-engineer): R5 corrections to README job 2, report and verification (2026-11-11)

**Agent status:** COMPLETE. 11:09:55 to 11:40:48 EST (about 31 of 120 min). Work order: `work-order-C4-hadoop-engineer.md`. No guard blocks. No core, contract or stable-ID change.

**Process deviation (for the human):** the agent edited `SourceJobPolicySuite.scala` with a Python script. The work order requires the Edit or Write tools only. The edit bypassed the scalafmt PostToolUse hook, and the agent's first `sbt check` then failed `scalafmtCheck`. The agent ran `hadoop/Test/scalafmt` and the second check passed. The file is under `modules/hadoop/**`, so the path fence was not crossed, but the file-tool fence (P4) is structural only for the file tools, and this went around it.

## Items

| Item | Done | Tests (`SourceR5Suite` unless stated) |
|---|---|---|
| R5-MAJOR-1 | **OpenAlex:** corresponding IDs; location `doi`/`id`; ISSNs on every location; `host_organization` and its lineage (publisher `P` IDs become `UNSUPPORTED_NAMESPACE`); `funders`/`awards` ID members; `concepts[].id`/`wikidata` become `UNSUPPORTED_NAMESPACE`. **Crossref:** affiliation `id[]` for author, editor, chair and translator; editor, chair and translator ORCIDs. HADOOP.md tables corrected. 29 counter names, longest 55 characters; at most 76 job counters against Hadoop's limit of 120 (javap evidence). | 6 tests |
| R5-MINOR-3 | `rawNamespace` = the last field name when the source gives no label (CONTRACTS.md §5.6 line 701), including the C2 uses (`author.id` and `institutions[].id` become `id`; `subfield` becomes `id`) | "R5-MINOR-3: …"; pinned tests updated |
| R5-MINOR-1 | `J.raw`/`J.json` strip abstract keys; `MALFORMED_JSON` reason is fixed text with a position | 2 tests |
| R5-MINOR-2 | `cut` stops before `abstract` in any case, quoted or not; `strip` compares keys case-insensitively | 2 tests |
| R5-MINOR-4 | A 300-value `rawValue` is cut at 1000 characters; the counter holds 304 | `SourceJobPolicySuite` "R5-MINOR-4 …" |
| NIT-1 | Not-preserved `rawValue` is a JSON array of strings | "NIT-1: …" |
| NIT-2 | Docs say 55 characters; tested | "NIT-2 and the job 2 counter bound …" |

Expectations changed by design in `SourceR4Suite`, `SourceNormalizerSuite` and `SourceJobPolicySuite`: field-name labels, JSON-array values, the new cut, and a crafted line W112.

## Sample run (agent, `LocalSampleRun`, exit 0, two runs)

- **`source-normalize`:** INPUT 37, ACCEPTED 22, REJECTED 15, CONFLICT 2, unchanged from C3B.
- **Output:** UNSUPPORTED_IDENTIFIERS 165 (was 97: concepts and publisher IDs); FIELD_DIAGNOSTICS 12.
- **IdNotPreserved:** unchanged (relation 1, observed_orcids 2, referenced_works 113, related_works 50).
- **`source-rekey`:** unchanged.
- **Determinism:** two runs with the same run ID gave identical decompressed outputs (69 part files) and counters (140 lines).

## Agent's test results

`sbt -batch check` exit 0 (second attempt): hadoop 101, core 328, tests 16, Python 275; `inputs-sha256=3c8b4088…072284` over 253 files.

## Open items (human)

- R5-NIT-4: should the mapping versions be bumped?
- Not routed, outside the C4 list: OpenAlex `keywords[].id`, `sustainable_development_goals[].id`, `mesh[].descriptor_ui`, and the older `grants[]`. Should they be routed?
- The JSON-array `rawValue` changes the report format.
- About 13 `UnsupportedIdentifier` records per real OpenAlex work.

## Orchestrator verification (§8.2)

- Timer stopped (TaskStop). No sbt or java process left; no change outside `modules/hadoop`, `modules/core` (unchanged set) and `docs/agent-runs`.
- `caffeinate -i sbt -batch check > scratchpad/orch-check-c4.log 2>&1`: **exit 0** (observed, finished about 11:46 EST). core 328, hadoop 101, tests 16, Python 275, all passed. markTestRun `inputs-sha256=3c8b4088d36d38b34df7465fbb1f32a85275e7c31a29609389fab9f40a072284 over 253 relevant files`, equal to the agent's.
