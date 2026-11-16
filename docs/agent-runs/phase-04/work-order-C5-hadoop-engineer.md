# Work order C5: hadoop-engineer, R6 corrections and a generic no-silent-loss backstop for README job 2

**Authorized by the human 2026-11-11** ("address any remaining major findings … using the existing approved contracts"). Owner: hadoop-engineer. Only editing agent. **Wall-clock budget: 120 minutes, hard.** Run `date` at start and after every 3-4 edits; stop immediately when over budget and return FAILED or BLOCKED-ON with the item table.

**File changes only with the Edit or Write tools. No Python, sed or other scripted file edits** (C4 used one; that is a process deviation recorded for the human). You write only `modules/hadoop/**`. Preserve all uncommitted work (no `git checkout`, `restore`, `stash`, `reset`). No core, contract, schema or stable-ID change: if needed, stop that item, report BLOCKED-ON domain-engineer with the exact change, and continue. Do not invent a record for preserving valid IDs.

**Authority:** `review-R6-code-reviewer.md`, `review-R5-code-reviewer.md`, `C4-report-and-verification.md`, CONTRACTS.md §2.1 (P4-3, "never discarded silently") and §5.6.

## Why this work order is different

R4, R5 and R6 each found more unread identifier fields. Adding fields one at a time does not converge, so this work order asks for a structural guarantee.

## Items, in order

1. **Generic backstop (the main item).** After a record is normalized, walk the whole input JSON and track which members the normalizer consumed (read for any output, diagnostic or unsupported identifier). For every **unconsumed** member, at any depth, whose:
   - (a) string value is identifier-shaped: it normalizes under a §2 namespace, is an `https://openalex.org/…`, `https://orcid.org/…`, `https://doi.org/…`, `https://ror.org/…`, `https://www.wikidata.org/…` or other URL-form ID, or is an ISSN/ISBN-like pattern; or
   - (b) key looks identifier-like (`id`, `*_id`, `*_ids`, `doi`, `DOI`, `issn`, `ISSN`, `isbn`, `ISBN`, `orcid`, `ORCID`, `ror`, `wikidata`, `pmid`, `pmcid`, `member`, `prefix`, …; define the list exactly in code and HADOOP.md),

   emit one field diagnostic per record and field pattern, with a new code such as `UNROUTED_IDENTIFIER_FIELD` (values as a JSON array, bounded like the not-preserved diagnostic, abstract-stripped), and a counter under a bounded scheme (a fixed set or `OTHER`; respect the 120-counter limit).
   - An **explicit, documented exclusion list** in code and HADOOP.md names fields that are deliberately not identifiers or deliberately not reported. Every entry needs a one-line reason. Examples: `prefix` (derivable from the DOI), `member`, `keywords[].id`, `sustainable_development_goals[].id`, `mesh[].descriptor_ui`, `grants[]`, `issn-type`. Excluded fields must still not be silently counted as preserved.
   - Keep it deterministic and bounded per record.
   - **Test:** run both real samples (`datasets/samples/openalex/openalex-works.real.jsonl`, `datasets/samples/crossref/crossref-works.real.jsonl`) and the Phase 4 fixtures, and assert that the set of backstop hits is exactly the documented expected set. Also test an injected unknown identifier member at depth 3 that is reported.
2. **R6-MAJOR-1 routing:**
   - OpenAlex `volume.id` goes to `RELATED_WORK_ID_NOT_PRESERVED` and its counter (it names the parent work);
   - Crossref `update-policy` is routed as a DOI that is not a work identity: counted as not preserved, or listed as an exclusion with a reason. Pick one and document it;
   - OpenAlex `best_oa_location` (same handling as other locations) and top-level `institutions[]`;
   - Crossref `assertion[]`, `funder[].award[]`, `reference[].ISSN`/`ISBN` and `clinical-trial-number`, treated as optional, through the existing `Collector` paths.

   Fields not routed explicitly must then be caught by item 1.
3. **R6-MINOR-1:** strip and bound (`.take(80)` after `JsonExcerpt.strip`) the raw JSON in `J.year`. Test OpenAlex `publication_year` and the Crossref `date-parts` subtree with a nested abstract.
4. **NIT-1:** a member key containing whitespace (in `funders[]`, `awards[]`, `ids` and wherever keys become `fieldPath` segments) must not turn the whole work into `SCHEMA_FAILURE`. Report the value with a deterministic, whitespace-free path encoding (document it), or as a diagnostic. Test it.
5. **NIT-2** (doc wording: Unicode case folding), **NIT-3** (a nested list in a Crossref affiliation `id` becomes `UNEXPECTED_SHAPE`, per the `scalars` contract; test).

## Constraints

- Unit tests and small fixtures only.
- No network, AWS or large downloads; no whole-disk `find`; leave no background process.
- No stage, commit or push.
- Report guard blocks verbatim and do not retry a blocked command in any reworded or narrowed form. Keep Markdown, `.*` regexes and the test-marker path out of Bash command text.

## Validate and report

- `sbt -batch check > <scratchpad log> 2>&1; echo "sbt exit=$?"`: exit code, per-module counts, `markTestRun` hash.
- `LocalSampleRun` job 2 counters, including the new backstop counters, run twice to show determinism.
- The exact backstop hit set for the real samples.
- An item table with test names; files created and modified; the `docs/agents.md` §7 contract.
