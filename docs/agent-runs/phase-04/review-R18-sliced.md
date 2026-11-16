# R18: sliced code reviews of HP2 (2026-11-13)

Work order: `work-order-R18-sliced-reviews.md`. Three read-only code-reviewer instances ran in parallel, with no editing agent running and the marker current (HP2 orchestrator check `a8f1b811…c5dc37`). Budget 60 min each.

## U3: R17 carry-overs and docs. Verdict REQUEST-CHANGES (0 BLOCKER, 0 MAJOR, 1 MINOR, 3 NIT; all hadoop-engineer)

All nine R17 Hadoop items are fixed. Each behaviour fix has a test that would fail if the fix were reverted; the reviewer checked this by reading the code, without running it. Items covered: T2-MINOR-1, T2-NIT-1, T2-NIT-2, 0b, T1-MINOR-1, T1-NIT-1, R17-T4-1, R17-T4-2, R17-T4-3, T3-NIT-1, T3-NIT-2 and T3-NIT-3. The run order in the code (`HadoopPipeline.scala:169-182`) matches the HADOOP.md job numbering table, the job graph prose and the diagrams.

| ID | Severity | File:line | Finding |
|---|---|---|---|
| U3-MINOR-1 | MINOR | `modules/hadoop/HADOOP.md:1101` | Still says `orcid-normalize` is "Run order 6, after `source-rekey`". Since HP2 it runs after `mention-pairs`. |
| U3-NIT-1 | NIT | `HADOOP.md:969-970` vs `common/Common.scala:262` | The two give different bounds for `ScholarChain.TeamsBySource`: "3 sources x 5" in HADOOP.md, "4 sources x 5" in Common.scala. Only DBLP, OpenAlex and Crossref reach the team jobs. |
| U3-NIT-2 | NIT | `jobs/OrcidNormalizeJob.scala:55-59`; `HADOOP.md:1132-1133` | No test pins `SchemaFailure` in `IdKeyedRejects`, so removing it fails nothing. Add a membership assertion. |
| U3-NIT-3 | NIT | `HADOOP.md:1096-1098`, `:1235-1238` | The scanner refusal list leaves out the non-ASCII-name refusal. The ORCID test list does not name the new "HP2 item 0" `OrcidJobSuite` test. |

Also noted, already known from the HP2 risks: `HADOOP.md:1431` says "jobs 1 and 2" in the Job 4 section, which is outside the DBLP sections that the explanatory note covers.

Coverage: every file in the slice was read in the relevant ranges. Files outside the slice were read for one question each. The HP2 design section was checked for internal consistency and counters only; slices U1 and U2 own its mapping and team logic.

## U1: work topics and mention attributes. Verdict APPROVE (0 BLOCKER, 0 MAJOR, 2 MINOR, 4 NIT; all hadoop-engineer)

Passed on reading:
- Field mapping matches §5.10, §5.11 and D1 (c) and (g).
- `zip` alignment holds, because a nameless authorship rejects the whole work.
- Per-field validation runs, and records are validated again in `SourceSupport.validated` and `source-rekey`.
- Keys, the per-part UTF-8 sort, uniqueness and rekey counters are correct.
- Nulls are handled.
- No abstract is read, raw values go through `J.raw`, and the `INVALID_ATTRIBUTE` branch cannot carry personal text.
- Provenance is tested.

The review took about 25 minutes.

| ID | Severity | File:line | Finding |
|---|---|---|---|
| U1-MINOR-1 | MINOR | `UnroutedIdentifiers.scala:251-254, 276-278` | No test fails if the new backstop read rules are removed or widened. Requested: crafted identifier-shaped values in OpenAlex `raw_affiliation_strings[k]` and Crossref `affiliation[j].name` (for example a ROR or DOI URL). The test should pin that the value is kept in `affiliationTexts`, is no longer an `UNROUTED_IDENTIFIER_FIELD` hit, and that a sibling `affiliation[j].id` is still reported. |
| U1-MINOR-2 | MINOR | `UnroutedIdentifiers.scala:254, 276, 278`; `HADOOP.md:947-949` | An affiliation or subject value that is entirely an identifier (for example `https://ror.org/…`) used to be counted. It is now kept as text and counted nowhere. HADOOP.md mentions only identifiers inside text. |
| U1-NIT-1 | NIT | `SourceLinks.scala:266-276`; `HADOOP.md:912-913` | Crossref `affiliationTexts` keeps the `name` of affiliations that have an `id`. That is defensible, but the docs should state it as the chosen reading. |
| U1-NIT-2 | NIT | `SourceLinks.scala:222-225` | A non-text OpenAlex `author.display_name` is dropped without an `UNEXPECTED_SHAPE` diagnostic. |
| U1-NIT-3 | NIT | `SourceLinks.scala:42, 85, 116, 227, 279` | Some `ujson.Null` branches cannot run, and `link` returns `None` silently when `StableIds.sourceWork` fails, which also cannot happen. |
| U1-NIT-4 | NIT | `HP2Suite.scala:86-87` | The comment says the REAL samples carry topics and subjects, but nothing asserts on the REAL Crossref sample's subjects. |

**Orchestrator disposition of U1-MINOR-2 (routine, hadoop-internal backstop behaviour, no contract change):** keep the value in `affiliationTexts` and also count or report it in the backstop as before when the whole value is identifier-shaped, so that no identifier silently disappears. This brings back the coverage the backstop had before HP2 and does not change any `core` contract.

## Consolidated

| Slice | Verdict | BLOCKER | MAJOR | MINOR | NIT |
|---|---|---|---|---|---|
| U1 | APPROVE | 0 | 0 | 2 | 4 |
| U2 | APPROVE | 0 | 0 | 4 | 4 (NIT-2 = U3-NIT-1) |
| U3 | REQUEST-CHANGES | 0 | 0 | 1 | 3 |

All three slices finished inside the 60-minute budget; timer `bjs7c9f6e` was stopped. All findings were folded into HP3 item 0 (`work-order-HP3-hadoop-engineer.md`).

## U2: teams for every source. Verdict APPROVE (0 BLOCKER, 0 MAJOR, 4 MINOR, 4 NIT; all hadoop-engineer)

Checked by reading the code and confirmed: one `MentionTeam` per source work of every source, with the core validator applied. Only DBLP works emit `M` mentions, so nothing is curated twice. Authorships use 1-based positions. Pairs are exactly n(n-1)/2, in canonical order, with year and provenance copied from the team. The same oversize policy applies to every source: teams are flagged, counted and reported, never dropped. Tie-breaks are deterministic. The DBLP filter in the byte-identity test is sound. The run-order change is safe and pinned (HP2Suite:406-409). The job 5 year join is tested, and the new report and counters are bounded.

| ID | Severity | File:line | Finding |
|---|---|---|---|
| U2-MINOR-1 | MINOR | `HP2Suite.scala:459-537` | The byte-identity test compares the all-source run with a DBLP-only run of the current code. It does not compare DBLP output with the pre-HP2 base; only the agent's sample-run comparison does that, and the orchestrator did not re-check it. The giant team's pairs are excluded. Suggestion: pin a golden or digest of the DBLP team, authorship and pair lines. |
| U2-MINOR-2 | MINOR | `SourceJobPolicySuite.scala:621-636` | The retention test filters out skipped jobs, so it would still pass if the team jobs went back to being skipped in an external-only run. No test asserts that `runC` or `runA` produces teams, authorships or pairs. |
| U2-MINOR-3 | MINOR | `MentionTeamsJob.scala:250-262`, `Teams.scala:32-46` | No test covers an OpenAlex/Crossref work kept in two snapshots (W105 in `runC`) merging into one team with 0 rejects. No test checks non-DBLP team, authorship or pair provenance (SCHOLARCHAIN, `sourceRecordIds`, upstream snapshots). |
| U2-MINOR-4 | MINOR | `HadoopPipeline.scala:551-552, 569`; `HadoopDriver.scala:111-114` | The full oversize-team list goes into the driver, `counters.json` and stdout with no cap. HP2 extends this to OpenAlex and Crossref, whose real data has many large teams. Cap it as R8-MINOR-3 did for blocks (count plus the top N; the full list stays in `reports/oversize-teams/`). |
| U2-NIT-1 | NIT | `HadoopDriver.scala:14` | The class doc still says job 6 runs "for DBLP inputs". |
| U2-NIT-2 | NIT | `Common.scala:262` | The "4 sources x 5" bound is wrong: 3 x 5 in practice, 5 x 5 by enum. Same item as U3-NIT-1. |
| U2-NIT-3 | NIT | `HadoopDriver.scala:107-114` | No test covers the `largest team <SOURCE>` summary line or `largestTeamBySource` in `counters.json`. The `oversize team` line leaves out the source. |
| U2-NIT-4 | NIT | `MentionTeamsJob.scala:99-100` | The wording "`source-rekey`'s predecessor `source-normalize`" is awkward. |

Coverage: the team jobs, `Teams.scala`, `HadoopDriver` and HP2Suite item 4 in full; the team wiring in `HadoopPipeline` and the new counters in `Common`; the retention test. Other files were read for single questions only. The review finished inside the budget.
