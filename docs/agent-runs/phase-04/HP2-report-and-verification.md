# HP2 (hadoop-engineer): `work-topics`, `source-mention-attributes`, teams for every source, report and verification (2026-11-13)

**Agent status:** COMPLETE. 15:42 to 16:34 EST (about 52 of 150 min). Work order: `work-order-HP2-hadoop-engineer.md`. Edit/Write only; writes only under `modules/hadoop/**`; no core, contract, dataset or stable-ID change (no core gap). One guard block (B10, a dot-leading glob in a read-only grep), verbatim in the agent report, not retried; Read used instead.

## Items

| Item | Result | Tests |
|---|---|---|
| 0 (R17 carry-overs) | iD-keyed ORCID reject meets the valid record (both rejected, `CONFLICT_RECORDS` 1); blank/whitespace ORCID values skipped; OVERSIZE/UNCLOSED through the job; crafted ORCID input with `part-of`, `version-of`, `self` and openalex W IDs through `orcid-normalize` and `exact-identifiers` with non-empty assertions; `source` in the reverse WORK_ID tuple; Hadoop-side tests of the blank skip and every-namespace non-canonical flagging; docs now say the validator agrees (only DS3 differences remain); "below" → "above"; `SourceR5Suite` comment; scanner refuses non-ASCII names; fail-closed branches documented | `OrcidJobSuite`, `ExactIdentifierSuite`, `OrcidNormalizerSuite`, `DblpRecordScannerSuite` |
| 1 | HADOOP.md design section "Work-topic links, source mention attributes and teams for every source"; graph, numbering, counters, reports updated | — |
| 2 | `source/SourceLinks.scala`: OpenAlex `topics[i]`/`primary_topic` → `tp1:openalex:T…` (null if invalid), label, `sourceScore`; Crossref `subject[i]` → null topic ID, label; validated, re-keyed, sorted | `HP2Suite` (golden, crafted shapes, all samples valid, curated valid/unique/sorted) |
| 3 | One `SourceMentionAttributes` per OpenAlex/Crossref mention (`am1:`): display name, position label, affiliation texts, given/family, `authenticated-orcid`; newly read fields became backstop read rules; `source-normalize` counters unchanged on all samples | `HP2Suite` golden attributes |
| 4 | Run order now dblp-extract, source-normalize, source-rekey, mention-teams, mention-pairs, …; teams, authorships and pairs for every source; same oversize policy; counters `ScholarChain.TeamsBySource`; report `team-stats-by-source` (`source-team-stats-v1`); `largestTeamBySource`; job 5 gets OpenAlex/Crossref years | `HP2Suite` (per-source teams; `yearDistance`; DBLP byte-identical to a DBLP-only team run; oversize non-DBLP teams counted, never dropped) |
| 5 | Full check 448 s (shared run moved into `HP2Suite`) | — |

## Sample run (agent; `LocalSampleRun` twice, same run ID, threshold 500, 2 reducers, max 50, `chunk-sorted-v1`)

- Determinism: 584 files, 580 byte-identical; the 4 that differ are `run-manifest.json` (root, start time), `counters.json` (root path) and their `.crc`.
- DBLP byte-identical to before HP2 (66 of 66 checks; DBLP lines in team/authorship/pair files equal the base, in order).
- `work-topics` 40 (OpenAlex 14 + 20, Crossref 6 + 0); `source-mention-attributes` 53 (= curated author mentions).

| Source | Teams | Authorships | Pairs | Max team | Largest pair expansion | Oversize |
|---|---|---|---|---|---|---|
| DBLP | 286 | 3955 | 544 227 | 1000 (Giant24) | 499 500 | 1 |
| OpenAlex | 13 | 28 | 26 | 5 | 10 | 0 |
| Crossref | 11 | 25 | 25 | 5 | 10 | 0 |

- Job 5: `MENTION_MENTION.yearDistance` omissions 93 → 0; candidate counts unchanged (MENTION_MENTION 1387, WORK_WORK 11 243).
- Rejects unchanged (dblp-extract 26, source-normalize 15, orcid-normalize 11, others 0).

## Risks (agent)

- Older HADOOP.md DBLP sections still say "job 2/3" for `mention-teams`/`mention-pairs` (a note explains).
- The DBLP byte-identity unit test leaves out the giant team's pairs (covered only by the sample-run comparison).
- Identifiers inside affiliation or subject text are now in consumed fields (backstop residual, as for titles).
- OpenAlex `affiliations[].raw_affiliation_string` not read.
- Runtime margin 52 s.

## Agent's test results

`sbt -batch check` exit 0 (448 s): Python 360, hadoop 209, core 384, tests 16. markTestRun `inputs-sha256=a8f1b811fac353e43850116bc7876c4b923f75447da8b88ca2ff97fef2c5dc37 over 305 relevant files`.

## Orchestrator verification (§8.2)

- Timer stopped.
- No sbt or java left; no change outside `modules/hadoop`, `modules/core`, `datasets`, `docs/agent-runs`; no `modules/core` or `datasets` file newer than DS5.
- `caffeinate -i sbt -batch check > scratchpad/orch-check-hp2.log 2>&1`: **exit 0** (observed, 16:35:13 to 16:42:41 EST; 437 s). Python 360, core 384, hadoop 209, tests 16. markTestRun `inputs-sha256=a8f1b811fac353e43850116bc7876c4b923f75447da8b88ca2ff97fef2c5dc37 over 305 relevant files`, equal to the agent's hash.
- HP2 accepted as verified COMPLETE, pending R18 (`work-order-R18-sliced-reviews.md`).
