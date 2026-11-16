# Work order DS4: dataset-engineer, align the dataset validator with Hadoop's ORCID external-ID rule

**Authorized by the human 2026-11-13** (decision register, "HP1 review decisions", item 3: Hadoop's rule is the reference). Owner: dataset-engineer. Only editing agent. **Wall-clock budget: 60 minutes, hard.** Run `date` at start and after every 3-4 edits; stop when over budget and return FAILED or BLOCKED-ON with the item table.

Edit or Write only (the generators may be rerun after editing them with Edit; report which files they rewrote). Write only `datasets/**`. No network, no downloads. Preserve all uncommitted work. Keep every fixture synthetic.

Reference rule (from `modules/hadoop/HADOOP.md`, "ORCID normalizer", and `modules/hadoop/src/main/scala/scholarchain/hadoop/common/Identifiers.scala`, read only): for an ORCID claimed work, only **group-level** `common:external-id` elements under `activities:group/common:external-ids` are read (not those nested inside `work:work-summary`), and the `common:external-id-type` is stripped (Java whitespace) and matched **case-insensitively**.

## Items

1. `datasets/scripts/parsers.py`: read ORCID work external IDs at group level only, with a case-insensitive type; keep the core §2 value rules and the non-canonical flagging. Update the ORCID "Identifier read rules" in `datasets/schemas/orcid.md` (and the generated `phase4-fixtures.md` via the generator).
2. **Fixture where the two rules used to disagree:** add synthetic ORCID record(s) (a new file under `samples/orcid/phase4/`, with sidecar and manifest entry, or records added through the generator with a `GENERATOR_VERSION` bump) covering: a DOI present only inside a `work:work-summary` (not read by either side now), and a group-level external-id whose type is written `DOI` (read as `doi` by both). Document each case.
3. **R14-NIT-1:** test `java_strip` / `JAVA_WHITESPACE` against the full 25-character Java whitespace set.
4. Python tests for items 1-3; manifest and sidecars consistent.

If a Hadoop test breaks (for example the cross-check `OrcidNormalizerSuite` "non-canonical: Hadoop flags exactly the values the dataset validator flags on every sample", or ORCID record counts), do not edit `modules/**`: report the exact test, assertion and new value as BLOCKED-ON hadoop-engineer.

## Constraints

- No network, AWS or downloads; leave no background process. Run sbt in the foreground; do not wait on background notifications; do not edit while a check runs.
- No stage, commit or push. Report guard blocks verbatim; never retry a blocked command in any form. Keep Markdown, `.*` regexes and the test-marker path out of Bash command text. macOS has no `timeout`.

## Validate and report

`sbt -batch check > <scratchpad log> 2>&1; echo "sbt exit=$?"`: exit code, counts, `markTestRun` hash (or exact failing tests for routing). Item table; files changed; the `docs/agents.md` §7 contract.
