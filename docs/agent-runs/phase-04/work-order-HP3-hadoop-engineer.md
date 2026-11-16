# Work order HP3: hadoop-engineer, `refine-then-chunk-v1` and the Phase 4 acceptance sample run

**Authorized by the human 2026-11-12** (decision register, "D1 decisions" item 6: `refine-then-chunk-v1`, including deterministic fallback behaviour and accounting for omitted pairs) and 2026-11-13. Owner: hadoop-engineer. Only editing agent. **Wall-clock budget: 180 minutes, hard** (150 plus 30 for the R18 carry-overs). Run `date` at start and after every 3-4 edits; stop when over budget and return FAILED or BLOCKED-ON with the item table.

Edit or Write only (no scripted edits). Write only `modules/hadoop/**`. Preserve all uncommitted work. No core, contract, dataset or stable-ID change.

Authority: README Phase 4 job 4 and "A giant reducer group … must include maximum block size, fallback keys, counters, and a policy for oversize groups"; P4-9; CONTRACTS.md §2.3 (Hadoop-defined key functions under `<function>:<value>`, versioned) and §8.1; `decision-package-D1.md` "Refined fallback keys"; HADOOP.md "Job 4" and "Job 5".

## Items, in order

0. **R18 carry-overs** (`review-R18-sliced.md`; do these first, each with a revert-sensitive test where it changes behaviour):
   - **U1-MINOR-1:** add a crafted test with identifier-shaped values (a ROR URL, a DOI URL) in OpenAlex `raw_affiliation_strings[k]` and Crossref `author[i].affiliation[j].name`. It must pin three things:
     - the value is kept in `affiliationTexts`;
     - the new backstop read rules behave as documented;
     - a sibling `affiliation[j].id` is still reported.

     Removing or widening the rules in `UnroutedIdentifiers.scala:251-254, 276-278` must make the test fail.
   - **U1-MINOR-2 (orchestrator decision):** when a consumed affiliation or subject value is, as a whole, identifier-shaped (any `valueKind` the backstop already recognises), keep it in `affiliationTexts` or as the label, and also count or report it in the backstop as before HP2, so no whole-value identifier silently disappears. Test it. Update HADOOP.md around lines 947-949.
   - **U1-NITs:**
     - In HADOOP.md, state that Crossref `affiliationTexts` keeps the `name` of affiliations that have an `id`.
     - Report a non-text OpenAlex `author.display_name` as `UNEXPECTED_SHAPE` (`SourceLinks.scala:222-225`).
     - Remove or comment the unreachable `ujson.Null` branches (`SourceLinks.scala:85, 116, 227, 279`).
     - Assert on the REAL Crossref sample's subjects, or fix the comment at `HP2Suite.scala:86`.
   - **U2-MINOR-1:** pin the DBLP team, authorship and pair lines (including the giant team's pairs, or a digest of them) against a golden or digest from the pre-HP2 base output, so that DBLP byte-identity with the pre-HP2 output is tested, not only shown by a sample-run comparison. If the pre-HP2 output can no longer be produced, say how the golden was derived.
   - **U2-MINOR-2:** an external-only run (`SourceJobPolicySuite` `runC`, or `SourcePipelineSuite` `runA`) must assert that `mention-teams` and `mention-pairs` are not skipped and produce teams, authorships and pairs. The retention test's `filterNot(skipped)` must not hide a revert.
   - **U2-MINOR-3:** test the case where an OpenAlex or Crossref work kept in two snapshots (W105 in `runC`) merges into one team with both upstream snapshots and 0 rejects in `mention-teams` and `mention-pairs`. Also test non-DBLP team, authorship and pair provenance: SCHOLARCHAIN source type, `sourceRecordIds`, upstream `(OPENALEX|CROSSREF, snapshot)`.
   - **U2-MINOR-4:** cap the oversize-team list in the driver, `counters.json` and stdout the way R8-MINOR-3 capped blocks: a count plus the largest N, with the full list left in `reports/oversize-teams/`. Include the source in the `oversize team` summary line. Test it.
   - **U2-NITs:**
     - Fix the `HadoopDriver.scala:14` doc ("for DBLP inputs").
     - Correct the `TeamsBySource` bound in `Common.scala:262` and `HADOOP.md:969-970` to one consistent statement (U3-NIT-1).
     - Test the `largest team <SOURCE>` summary line and `largestTeamBySource`.
     - Reword `MentionTeamsJob.scala:99-100`.
   - **U3-MINOR-1:** `HADOOP.md:1101` still has the stale "Run order 6, after `source-rekey`". Use the current position, after `mention-pairs`.
   - **U3-NIT-2:** add a membership assertion that pins `SchemaFailure` in `IdKeyedRejects` (`OrcidNormalizeJob.scala:55-59`).
   - **U3-NIT-3:**
     - Add the non-ASCII-name refusal to the scanner refusal list (`HADOOP.md:1096-1098`).
     - Name the "HP2 item 0" test in the `OrcidJobSuite` entry of the ORCID test list (`HADOOP.md:1235-1238`).
     - Fix `HADOOP.md:1431` ("jobs 1 and 2" in Job 4).
1. **Design note first** (HADOOP.md, job 4): `refine-then-chunk-v1`:
   - for an author-mention block over `max-block-size`, re-block its members by `name-given-surname-v1:<folded full given names + surname>`; if a refined block is still oversize, by `name-coauthor-v1:<surname initial>|<coauthor surname initial>` (one key per coauthor; only for teams under the oversize-team threshold);
   - for a work block, `title-token-year-v1:<token>|<year>`, then `title-token-pair-v1:<t1>|<t2>` (the two rarest tokens of the title in byte order; define "rarest" deterministically, e.g. by global token block size computed in the job, ties by byte order);
   - a refined block still oversize falls back to `chunk-sorted-v1`;
   - every key passes core §2.3 syntax; each function carries its version;
   - loss accounting: pairs implied by the original oversize block that no refined or chunked block emits are counted as not emitted, per level (new counters), and the identity IMPLIED = EMITTED + NOT_EMITTED still holds per original block;
   - `MatchCandidate.blockKeys` may include refined keys; `candidateId` unchanged (block keys are not an ID input); `hadoop-preliminary-features-v1` unchanged (`blockKeyCount` already documented as policy-dependent).
2. **Implement** `refine-then-chunk-v1` as the default `oversize-block-policy` (keep `chunk-sorted-v1` and `skip-oversize-v1`), deterministic, bounded reducer memory, with one extra pass only for oversize members if needed.
3. **Tests:** each new key function (Unicode, missing given names, missing year, single-token titles); the policy at max, max+1 and very large (refinement succeeds, partially succeeds, falls back); loss counters and the identity; determinism (byte-identical rerun); the common-name fixture (`placeholder a`) and the 193-member `title-token-v1:synthetic` block now refine; unknown policy still fails at setup.
4. **Phase 4 acceptance sample run:** keep the full check under 500 s. Then run `LocalSampleRun` twice with the same run ID and the default policy (reduce tasks 2, max-block-size 50), compare every data file byte for byte (name every differing file and why), and report the README Phase 4 list: job graph, mapper and reducer key-value contracts (point to HADOOP.md sections), partition counts, counters per job, rejected records per job and code, output paths, maximum observed team size and largest pair expansion (per source), and the largest observed blocking group before and after refinement, with pairs emitted/not emitted per policy level. Also run once with `chunk-sorted-v1` for comparison.
5. **README job 7 check:** confirm (and document in HADOOP.md, with a table) which curated outputs Spark reads for "work, author-mention, team, pair-candidate, topic, institution, and other selected enrichment files", with paths and partition columns; no new job unless something is missing (if so, report rather than build).

## Constraints

- No network, AWS or downloads; leave no background process. Run sbt in the foreground (`testOnly` first, full check last); do not wait on background notifications; do not edit while a check runs.
- No stage, commit or push. Report guard blocks verbatim; never retry a blocked command in any form. Keep Markdown, `.*` regexes and the test-marker path out of Bash command text. macOS has no `timeout`.

## Validate and report

`sbt -batch check > <scratchpad log> 2>&1; echo "sbt exit=$?"` (exit, counts, total time, hash); the item 4 sample-run report; item table with test names; files changed; the `docs/agents.md` §7 contract.
