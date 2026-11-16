# CD2 (domain-engineer): CD1 review fixes, report and verification (2026-11-13)

**Agent status:** COMPLETE. 03:05:02 to 03:19:29 EST (about 15 of 75 min). Work order: `work-order-CD2-domain-engineer.md`. Edit only, under `modules/core/**`. No ID formula, record, field, frozen example, negative fixture, `field-sets.json` or vectors change. No guard blocks.

## Items

| Item | Change | Tests |
|---|---|---|
| R11-MINOR-1 | `claimedWorkErrors`: claimed external IDs in any §2 namespace (normal form), per the D1 text; `ExactIdentifierOccurrence` validator unchanged; §5.9 and §7.1 state that non-work-namespace claimed IDs stay on the `PersonRecord` and never become occurrences | PersonRecordSuite "claimed works: non-work-namespace IDs live on the person record, never as occurrences" (2 old rejection assertions replaced, occurrence-side rejections now pinned) |
| R11b-1 MINOR-A | — | U+00A0, U+2007, U+202F, U+3000 in `fieldPath` rejected with exact errors (ExactIdentifierSuite, SourceWorkTopicSuite) |
| R11b-1 MINOR-B | — | Real messages asserted (SourceWorkTopicSuite, SourceMentionAttributesSuite) |
| R11b-1 MINOR-C | — | `rawName` normalizing to empty; empty relationship token (PersonRecordSuite) |
| R11b2-MINOR-1 | — | RECORD_ID for OPENALEX and ARXIV, wrong namespace, versioned arXiv (ExactIdentifierSuite) |
| R11b-1 MINOR-D, NIT-1, NIT-2, NIT-3; R11-NIT-1; R11b2-NIT-1, NIT-2 | §9 coverage claim narrowed and true; test retitled; example config header; the four D1 types appended at the end of `RecordTypes.All`; §5.6 range (§5.6, §5.8, §5.10); §7.1 message template; §5.8 X2 exclusion; §11.11 change log | layout test pins the last four entries |

## Agent's test results

`sbt -batch check` exit 0 (412 s): core 384, hadoop 153, tests 16, Python 282. markTestRun `inputs-sha256=ce84fff671905df37fba2dbec032a4acfa1f67cf8095c301b31298c61acc76c4 over 290 relevant files`.

## Risks (agent)

- A `PersonRecord` with `orcid`, `dblp-pid` or `openalex` A claimed IDs now validates; the Hadoop ORCID normalizer must not emit occurrences for them (HP1 note).
- The pre-existing `UnsupportedIdentifier` `fieldPath` check is unchanged (documented in §5.6).

## Orchestrator verification (§8.2)

- Timer stopped; no sbt or java process left (checked in the verification command).
- No change outside `modules/hadoop`, `modules/core`, `datasets` and `docs/agent-runs`; `vectors-v1.json` equals HEAD.
- `caffeinate -i sbt -batch check > scratchpad/orch-check-cd2.log 2>&1`: **exit 0** (observed, 03:20:21 to 03:27:02 EST; 391 s). core 384, hadoop 153, tests 16, Python 282. markTestRun `inputs-sha256=ce84fff671905df37fba2dbec032a4acfa1f67cf8095c301b31298c61acc76c4 over 290 relevant files`, equal to the agent's hash.
- CD2 accepted as verified COMPLETE; reviewed together with DS2 (R13).
