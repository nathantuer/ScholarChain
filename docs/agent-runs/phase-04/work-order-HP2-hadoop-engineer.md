# Work order HP2: hadoop-engineer, `work-topics`, `source-mention-attributes`, and teams/authorships/pairs for all sources

**Authorized by the human 2026-11-12** (decision register, "D1 decisions" items 3, 4, 7). Owner: hadoop-engineer. Only editing agent. **Wall-clock budget: 150 minutes, hard.** Run `date` at start and after every 3-4 edits; stop when over budget and return FAILED or BLOCKED-ON with the item table.

Edit or Write only (no `sed`, `awk` or script edits of any file; HP1b's deviation must not repeat). Write only `modules/hadoop/**`. Preserve all uncommitted work. No core, contract, dataset or stable-ID change: use the core types `SourceWorkTopic`, `SourceMentionAttributes`, `MentionTeam`, `MentionAuthorship`, `MentionPairCandidate`, their validators, `RecordKeys` and `CuratedLayout` record types (`work-topics`, `source-mention-attributes`, and the existing derived types). If core lacks something, report BLOCKED-ON domain-engineer and continue.

Authority: README Phase 4 job 2 ("preserve author identifiers, affiliations, topic identifiers…"), job 6 (publication teams, author-paper records, candidate pairs, n(n-1)/2, provenance, large-team reporting) and job 7 (topic files for Spark); CONTRACTS.md §5.3, §5.10, §5.11, §6.1, §6.2, §7.1; `decision-package-D1.md` sections (c), (g) and "Teams, authorships and coauthor pairs".

## Items, in order

0. **R17 carry-overs (`review-R17-sliced.md`), first:** T2-MINOR-1 (local-runner case: a valid ORCID record of iD X and an iD-keyed reject of X meet; both rejected, `Conflict` = 1), T1-MINOR-1 (crafted input with a non-`self` ORCID relationship and an `openalex` W claimed ID so the curated-agreement assertions are non-empty; require non-empty), T1-NIT-1 (add `source` to the reverse WORK_ID tuple), R17-T4-2 (crafted `OrcidNormalizerSuite` cases: blank/whitespace/missing external-id value skipped; non-canonical flagged for a non-`doi` namespace such as `arXiv:…`), R17-T4-1 and T3-NIT-1 (HADOOP.md and `Identifiers.scala` now say the validator agrees; list only the real differences), R17-T4-3 (HADOOP.md "below" → "above"), T3-NIT-2 (`SourceR5Suite` comment), T3-NIT-3 (ASCII check on scanner names), T2-NIT-1/2 (document fail-closed core-validation branches; ORCID OVERSIZE/UNCLOSED through the job if cheap).
0b. **Small carry-overs:** the stale `common/Identifiers.scala` doc (about lines 37-41) now that the validator follows Hadoop's ORCID rule (DS4); keep the cross-check test, re-pinned if needed. Keep Hadoop's handling of a blank group-level ORCID external-ID value (skipped; Hadoop is the reference, R16 S6 routing; the validator aligns in DS5) and pin it with a test that runs the DS4 fixture `datasets/samples/orcid/phase4/external-id-rule/…` through `orcid-normalize` (also covers R16 S5-NIT-2 and S6-NIT-6).
1. **Design note first** (HADOOP.md): which normalizer fields feed each new record, keys, layout, counters, and how teams/pairs for OpenAlex and Crossref are built from their curated works and mentions.
2. **`work-topics`** from OpenAlex `topics[]` and `primary_topic` (with `topicId` `tp1:openalex:T…`, `label`, `sourceScore` = OpenAlex `score`) and Crossref `subject[]` (`topicId` null, `label`), validated, one record per `fieldPath`, sorted per §6.1. A `primary_topic` that repeats a `topics[]` entry is still its own `fieldPath` record unless that breaks a key rule; document.
3. **`source-mention-attributes`** from OpenAlex `authorships[]` (`raw_author_name` vs `author.display_name` → `sourceDisplayName`, `author_position` → `positionLabel`, `raw_affiliation_strings` → `affiliationTexts`) and Crossref `author[]` (`given`, `family`, `sequence` → `positionLabel`, `affiliation[].name` → `affiliationTexts`, `authenticated-orcid` → `orcidAuthenticated`); `mentionId` = the existing `am1:`. Remove the corresponding fields from the backstop/`IdNotPreserved` counting only where they are now preserved, and update pinned expectations with reasons.
4. **Teams, authorships and pairs for OpenAlex and Crossref** (README job 6 extended): `MentionTeam`, `MentionAuthorship`, `MentionPairCandidate` from every source's retained works and mentions, with the same oversize-team policy, counters (per source) and reports; DBLP output unchanged byte for byte (test). Job 5 then gets years for OpenAlex/Crossref mentions; update job 5 expectations (fewer `yearDistance` omissions) with reasons.
5. **Test runtime:** the full check is about 430-480 s. Keep it under 500 s after HP2 (share pipeline runs; avoid new full-pipeline runs).

## Tests

- Each new record type: golden records from the Phase 4 OpenAlex and Crossref fixtures and the real samples; every line passes the core validator; keys unique; sorted.
- Teams for all sources: counts per source, n(n-1)/2 per team, oversize-team handling, DBLP byte-identical to before.
- Determinism: byte-identical rerun.

## Constraints

- No network, AWS or downloads; leave no background process. Run sbt in the foreground (`testOnly` first, full check last); do not wait on background notifications; do not edit while a check runs.
- No stage, commit or push. Report guard blocks verbatim; never retry a blocked command in any form. Keep Markdown, `.*` regexes and the test-marker path out of Bash command text. macOS has no `timeout`.

## Validate and report

`sbt -batch check > <scratchpad log> 2>&1; echo "sbt exit=$?"` (exit, counts, total time, hash); `LocalSampleRun` twice with byte comparison (new record counts per source, team counts per source, maximum team size and largest pair expansion per source); item table with test names; files changed; the `docs/agents.md` §7 contract.
