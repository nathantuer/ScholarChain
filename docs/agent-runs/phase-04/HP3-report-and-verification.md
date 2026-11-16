# HP3 (hadoop-engineer): R18 carry-overs, `refine-then-chunk-v1`, Phase 4 acceptance sample run, job 7 check. Report and verification (2026-11-13)

**Agent status:** COMPLETE, about 76 of 180 min (17:42 to 18:57 EST). Work order: `work-order-HP3-hadoop-engineer.md`.
- Edit/Write only, and writes only under `modules/hadoop/**`. No core, contract, dataset or stable-ID change.
- One guard block (B10, `.*` in a read-only grep), reported verbatim and not retried.
- The Bash tool moved long sbt commands to the background after 180 s on its own; the agent made no edits while they ran. The orchestrator checked in once (18:42) when the agent paused.

## Files

- Created: `jobs/RefineJob.scala`, test `RefineSuite.scala`, test `HP3CarryOverSuite.scala`.
- Modified: `HADOOP.md`, `jobs/BlockingJob.scala`, `jobs/CandidateJobs.scala`, `jobs/JobSupport.scala`, `jobs/MentionTeamsJob.scala`, `common/Common.scala`, `pipeline/HadoopPipeline.scala`, `pipeline/HadoopDriver.scala`, `source/UnroutedIdentifiers.scala`, `source/SourceLinks.scala`; tests `BlockingSuite`, `HP2Suite`, `SourceJobPolicySuite`, `SourcePipelineSuite`, `LocalSampleRun`.

## Items

| Item | Result | Tests |
|---|---|---|
| 0 U1-MINOR-1/2 | Identifier-shaped labels (ROR or DOI URL in affiliation text or subject) are kept as text and also reported or counted as before HP2 (new `UnroutedIdentifiers.LabelReads`); a sibling `affiliation[j].id` is still reported; removing or widening a rule fails the test | HP3CarryOverSuite "HP3 item 0 (U1-MINOR-1/2) …" |
| 0 U1-NITs | Crossref name-with-id reading documented; non-text `display_name` → `UNEXPECTED_SHAPE`; unreachable `ujson.Null` branches removed; REAL Crossref subjects asserted (all 5 empty) | HP3CarryOverSuite "U1-NIT-2"; HP2Suite |
| 0 U2-MINOR-1 | DBLP team (81 lines), authorship (1211) and pair (500 851, giant team included) digests pinned. **The golden comes from the current code**: no pre-HP2 tree exists, because HP1 and HP2 are uncommitted on top of `b58a0e9`. Pre-HP2 identity rests on HP2's sample-run comparison. | HP3CarryOverSuite "U2-MINOR-1" |
| 0 U2-MINOR-2/3 | External-only runs (`runA`, `runC`) produce teams, authorships and pairs. W105 merges into one team with both snapshots and 0 rejects. Non-DBLP provenance checked. | SourceJobPolicySuite, SourcePipelineSuite "HP3 item 0 (U2-MINOR-2/3)" |
| 0 U2-MINOR-4, NITs | Oversize-team list capped (count plus top 10; full list kept in the report); source named on summary lines; bound "3 x 5 = 15" in both places; driver doc and wording fixed | HP3CarryOverSuite "U2-MINOR-4", "U2-NIT-3" |
| 0 U3 | ORCID run order doc, `SchemaFailure` membership pinned, non-ASCII refusal listed, test list, "jobs 1 and 2" | HP3CarryOverSuite "U3-NIT-2" |
| 1 | HADOOP.md "`refine-then-chunk-v1`": keys, data flow, block identity (`parents`), per-level loss accounting, counters, reports, bounds, risks | — |
| 2 | `BlockPolicy.Default = RefineThenChunk`; new job `candidate-refine` (run order 9) for oversize members only, holding at most max+1 entries per reducer; `chunk-sorted-v1` and `skip-oversize-v1` outputs unchanged | — |
| 3 | Key functions (Unicode, missing given names or year, single-token titles); policy at max, max+1 and very large; loss identities; byte-identical rerun; common-name and `title-token-v1:synthetic` refine; level 2 at max 40; unknown policy fails at setup | RefineSuite (13), BlockingSuite |
| 4 | Sample run (below) | — |
| 5 | HADOOP.md "README job 7" table: all categories present (works, author mentions, teams, pair candidates, authorships, topics, work-topics, institutions, venues, work and mention attributes, exact identifiers, person records); partition columns `source`, `snapshot`, `run`; no new job | — |

## Agent assumptions (routine, Hadoop-internal)

- Added the companion key `title-prefix-year-v1` for prefix blocks, which have no single token.
- Level-2 groups are scoped inside their level-1 group. `parents` is part of block identity and of the PD2 shuffle keys; keys without parents keep their bytes.
- "Rarest" means global `title-token-v1` block size, ties broken by byte order.
- The core example config (`chunk-sorted-v1`, core-owned) and `TestSupport` are unchanged.

## Sample run (agent; `LocalSampleRun`, same run ID, 2 reducers, max-block-size 50)

- **Determinism:** default policy run twice (sr-a and sr-b); 614 files each, 610 byte-identical. `run-manifest.json`, `counters.json` and their `.crc` differ, and only in the root path.
- **Job graph:** 12 jobs: dblp-extract → source-normalize → source-rekey → mention-teams → mention-pairs → orcid-normalize → exact-identifiers → candidate-blocking → candidate-refine → candidate-member-join → candidate-pair-features → match-candidates.
- **Rejects:** unchanged (dblp-extract 26, source-normalize 15, orcid-normalize 11, others 0).
- **Largest team per source:** DBLP 1000 (499 500 pairs), OpenAlex 5 (10), Crossref 5 (10). Oversize teams 2, both DBLP.
- **Blocking groups:** the largest before refinement is `title-token-v1:synthetic` with 195 members. 29 oversize blocks with 2800 members imply 144 749 pairs. After level 1 there are 907 groups, none oversize (largest 50), so level 2 and the chunk fallback were not needed at max 50.

| Policy | Implied | Emitted | Not emitted | Candidates MM / WW |
|---|---|---|---|---|
| `refine-then-chunk-v1` (default) | 145 896 | 1147 direct + 4810 level-1 | 139 939 (level 1) | 1362 / 1414 |
| `chunk-sorted-v1` | 145 896 | 66 096 | 79 800 | 1387 / 11 243 |

Curated outputs other than `match-candidates` are byte-identical across the two policies.

## Risks (agent)

- **Policy effect that needs a human look:** the year-scoped level-1 work key `title-token-year-v1` drops every cross-year work pair from oversize title blocks. As a result, the new default emits far fewer WORK_WORK candidates than `chunk-sorted-v1` (1414 against 11 243). The loss is fully counted. The mention-mention effect is small (1362 against 1387).
- Level 2 is exercised only in tests.
- The token-size map in mapper memory grows with the number of distinct title tokens; this is not measured at full DBLP scale.
- `name-given-surname-v1` re-implements core's private name split; a test guards it against core's key.
- Check runtime is close to the limit: 486 s by sbt.

## Agent's test results

`sbt -batch check` exit 0 (486 s): Python 360, hadoop 230, core 384, tests 16. markTestRun `inputs-sha256=7f123476ad637ab8ca7fc027fc720f6b98cc3f2f0d65b4d02cd34d23d7b6a182 over 308 relevant files`.

## Orchestrator verification (§8.2)

- Timer stopped. No sbt or java process left running.
- No change outside `modules/hadoop`, `modules/core`, `datasets` and `docs/agent-runs`. No non-build file under `modules/core` or `datasets` is newer than HP2.
- `caffeinate -i sbt -batch check > scratchpad/orch-check-hp3.log 2>&1`: **exit 0**, observed 18:57:20 to 19:04:57 EST (448 s).
  - Python 360, tests 16, core 384, hadoop 230.
  - markTestRun `inputs-sha256=7f123476ad637ab8ca7fc027fc720f6b98cc3f2f0d65b4d02cd34d23d7b6a182 over 308 relevant files`, equal to the agent's hash.
- HP3 accepted as verified COMPLETE, pending R19 (`work-order-R19-sliced-reviews.md`).
- The decision on whether `refine-then-chunk-v1` stays the default is open for the human, because of the cross-year WORK_WORK loss.
