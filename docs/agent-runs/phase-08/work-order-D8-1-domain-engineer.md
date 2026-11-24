# Work order D8-1: domain-engineer, INSTITUTION summary subject and chunk document types

Budget: 40 minutes wall clock. Write `modules/core/**` only. Follow
`docs/agent-runs/phase-08/phase8-common-rules.md`. No AWS, no Git writes. Report with the
`docs/agents.md` §7 contract.

## Authority

- Human decision **H8-4** (`decision-register.md`): the `INSTITUTION` semantic-summary subject-type
  extension is approved on the conditions: existing stable IDs unchanged, existing contracts
  compatible, regression tests, documentation.
- Orchestrator ruling **O3**: add the `DocumentType` values that `ch1:` chunk IDs need for every
  summary subject, under the same conditions (additive; reversible before acceptance).

## Changes

1. `SummarySubjectType.Institution` with wire value `INSTITUTION`, appended **last** (existing
   wire values and ordinals unchanged). `StableIds.summarySubjectKinds(Institution)` =
   `InstitutionKinds` (`in1:`, `inf1:`). The `ss1:` formula is unchanged; only its input domain
   grows. Update the `SemanticSummary` validator if it enumerates subjects.
2. `DocumentType` values, appended after the existing four: `COMMUNITY_PROFILE`,
   `COLLABORATION_PATH`, `TOPIC_SUMMARY`, `INSTITUTION_SUMMARY` (Scala names `CommunityProfile`,
   `CollaborationPath`, `TopicSummary`, `InstitutionSummary`), each with a one-line scaladoc. Keep
   `WORK_METADATA` for compact paper summaries and `RESEARCHER_PROFILE` for researcher profiles
   (no new values for those). The `ch1:` formula is unchanged.
3. `CONTRACTS.md`: §3.5 (`ss1:` subject kinds; `ch1:` document types) and §5.15 notes, plus a
   change-log entry citing H8-4 and O3, stating that no existing ID changes.

## Regression tests (module-local, `modules/core/src/test/**`)

- Golden values: every existing frozen `ss1:` and `ch1:` vector/fixture still produces the same ID
  (run the existing frozen-vector suites unchanged; they must pass without edits).
- New: an `ss1:` for an `INSTITUTION` subject with `in1:openalex:I…` and with `inf1:…` is accepted
  and deterministic (literal expected ID computed by the formula); a non-institution kind as an
  INSTITUTION subject is rejected; an `in1:` subject under `TOPIC` is still rejected.
- New: `ch1:` with each new `DocumentType` is deterministic and distinct from the same inputs with
  another type; wire round trip (`fromWire`, codec) for every new value.

## Downstream impact (report it; do not edit other modules)

Scala 3 with `-Werror` makes a non-exhaustive match on `SummarySubjectType` a compile error. Known
matches outside core: `modules/storage/.../vectors/VectorMetadata.scala:102-124` (exhaustive; will
need an `Institution` case: storage-engineer, done at the start of S8-1); `SummariesJob.scala:1053`
iterates `values` (adds a zero counter `summaries.INSTITUTION` to future Spark run manifests; no
code change). Grep the whole repository (main and test, `tests/**` too) for other matches on both
enums and list every place that will not compile or will change behaviour, with its owner.

## Validation

- `sbt -batch "core/testOnly <your new and the frozen-vector suites>"` (short; see common rules),
  then `sbt -batch "core/scalafmt; core/Test/scalafmt"`. Do not compile storage; the orchestrator
  knows storage stays red until S8-1's first step.
