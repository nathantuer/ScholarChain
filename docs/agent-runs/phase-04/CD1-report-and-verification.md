# CD1 (domain-engineer): the four D1 contracts in core, report and verification (2026-11-12)

**Agent status:** COMPLETE. 10:35:47 to about 11:08 EST (about 33 of 150 min). Work order: `work-order-CD1-domain-engineer.md`. Writes only under `modules/core/**`, by Edit or Write (fixture bytes and hashes were computed by a script in the scratchpad, then written with the Write tool and compared with `cmp`). No stable-ID formula, existing record, field or frozen example changed; `vectors-v1.json` equals HEAD (agent and orchestrator checked).

## Items

| # | Item | Tests |
|---|---|---|
| 1 | `ExactIdentifierOccurrence`, enum `IdentifierRelation`, K1 (no group or conflict type), record type `exact-identifiers`, key `<namespace>:<value> <sourceRecordId> <fieldPath>`, partition helpers `RecordKeys.exactIdentifierPartition` / `exactIdentifierPartitionOfKey`, §6.1 partition sentence | ExactIdentifierSuite (16), 6 negative fixtures |
| 2 | `PersonRecord` + `ClaimedWork`, ORCID only, `normalizedName` checked against `name-norm-v1`, record type `person-records`, personal-data note; F1 deferred (tested: no `src1:orcid:`, `MatchCandidateKind` unchanged) | PersonRecordSuite (12), 3 negative fixtures |
| 3 | `SourceWorkTopic`, record type `work-topics`, `sw1:` recomputed, nullable `topicId`, required `label`, finite-or-null `sourceScore` | SourceWorkTopicSuite (9), 3 negative fixtures |
| 4 | `SourceMentionAttributes`, record type `source-mention-attributes`, `am1:` recomputed | SourceMentionAttributesSuite (8), 3 negative fixtures |
| 5 | §5.6 states `path-segment-v1` (text only) | — |
| 6 | `hadoop-local-example.conf:17` → `chunk-sorted-v1` (R8-MINOR-6) | HadoopConfigSuite assertion updated |
| — | CONTRACTS.md: §1, §5.3 rows, new §5.8-§5.11, §6.1, §6.2, §7.1, §8.1 note, §9, §10.2 "D1, approved 2026-11-12", §11.10 change log; 4 positive and 15 negative frozen files; `field-sets.json` additions; ContractSuite inventory 27 → 31 | ContractSuite (49) |

## Interpretations beyond the package's literal text (agent; for review and the human's information)

1. `RECORD_ID` must use the source's own §2.1 namespace (DBLP→`dblp`, OPENALEX→`openalex`, CROSSREF→`doi`, ORCID→`orcid`, ARXIV→`arxiv`).
2. `WORK_ID` and `AUTHOR_ID` rejected on person-record sources.
3. `ClaimedWork.title`/`year` nullable; `relationships` parallel to `externalIds` (same length, verbatim tokens); claimed `externalIds` limited to work namespaces.
4. D1 validators also reject Unicode space separators in `fieldPath`.
5. Only 15 rules have JSON negative fixtures; the rest are copy-based suite cases.
6. Inventory counts in ContractSuite and one HadoopConfigSuite assertion updated (required by items 1-6).

Orchestrator view: 1-4 tighten the approved designs consistently with existing approved rules (§2.1 record namespaces, `am1:`/`sw1:` defined over work records, `path-segment-v1`) and create no new ID, record kind or architectural change, so they are treated as routine implementation decisions; R11 is asked to check them, and they are listed for the human.

## Agent's commands and guard block

- First `sbt -batch check`: tests passed, but `markTestRun: relevant inputs changed while tests ran` (the agent edited CONTRACTS.md during the run). Rerun with no edits: exit 0.
- One guard block (B10, a `.*` grep pattern), verbatim in the agent report, not retried; literal `-e` patterns used afterwards.

## Agent's test results

`sbt -batch check` exit 0 (399 s): core 381, hadoop 153, tests 16, Python 275. markTestRun `inputs-sha256=73d621e2351d9d285b0b44dc2993d3a573e2f4d32e3a3559d75e78f00c7ab126 over 288 relevant files`.

## Orchestrator verification (§8.2)

- Timer stopped. No sbt or java process left. No change outside `modules/hadoop`, `modules/core` and `docs/agent-runs`; no `modules/hadoop` source newer than the work order (only `target/` test reports); `vectors-v1.json` equals HEAD.
- `caffeinate -i sbt -batch check > scratchpad/orch-check-cd1.log 2>&1`: **exit 0** (observed, 11:09 to 11:16:08 EST; 397 s). core 381, hadoop 153, tests 16, Python 275, all passed. markTestRun `wrote … inputs-sha256=73d621e2351d9d285b0b44dc2993d3a573e2f4d32e3a3559d75e78f00c7ab126 over 288 relevant files`, equal to the agent's hash.
- CD1 accepted as verified COMPLETE, pending review R11 (`work-order-R11-code-reviewer.md`).
