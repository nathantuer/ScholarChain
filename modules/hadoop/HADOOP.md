# ScholarChain Hadoop stage: README jobs 1 to 7 (packages B, C, D, HP1, HP2, HP3 and HX3)

Owner: hadoop-engineer (`modules/hadoop/**`). Contracts come from `modules/core/CONTRACTS.md`
(records §5.3, envelope §6.1, layout §6.2, normalization §2.2, configuration §8.1). This file
documents the Hadoop-owned decisions: the job graph, the key-value contracts, the partition
strategy, the duplicate policy, the entity table, the reject format and the report formats.
README job 2 (OpenAlex and Crossref normalization) is documented in its own section, "Job 2:
external source normalization", below; README job 4 (blocking) in "Job 4: researcher and work
blocking", which also maps internal job names to README job numbers; README job 5 (`MatchCandidate`
records) in "Job 5: candidate feature construction". Work order HP1 adds README job 2 for ORCID
("ORCID normalizer", `orcid-normalize`), README job 3 ("Job 3: exact identifiers",
`exact-identifiers`) and non-canonical identifier counting in jobs 1, 2 and the ORCID normalizer
("Non-canonical identifiers"). Work order HP2 adds `work-topics`, `source-mention-attributes` and
README job 6 for every source ("Work-topic links, source mention attributes and teams for every
source"). Work order HP3 adds `refine-then-chunk-v1` (`candidate-refine`, in "Job 4") and the
README job 7 check ("README job 7: graph export preparation"); work order HX3 makes its work
level 1 year-free and fixes the R19 review findings.

## Job graph

Eleven real `org.apache.hadoop.mapreduce` jobs since HP1 (`orcid-normalize` and `exact-identifiers`
below; README job 5 adds `candidate-member-join`,
`candidate-pair-features` and `match-candidates` after `candidate-blocking`; see "Job 5" below,
skipped when `candidate-blocking` is skipped), run in order by `HadoopPipeline.run` (driver:
`scholarchain.hadoop.pipeline.HadoopDriver`, a Hadoop `Tool`; options `--config`, `--input`
(repeatable), `--run-id`, `--started-at`, `--code-version`; since work order HX5 an unknown option, or a
repeated one other than `--input`, is a usage error with exit 2, and since work order HX7 so is a
known option in a value position (`--input --run-id`); a failed run exits 1, including a malformed
`--input` or `--started-at`; `HadoopDriverSuite`), each through
`Job.waitForCompletion` with the framework's shuffle and sort. `dblp-extract` runs first over the
DBLP inputs (skipped when there is none); `source-normalize` and `source-rekey` (README job 2,
section below) run second and third over the OpenAlex and Crossref inputs and are skipped when
there is none; `mention-teams` and `mention-pairs` (README job 6) run fourth and fifth over the
curated works of every source (work order HP2 moved them after README job 2; section "Work-topic
links, source mention attributes and teams for every source"). `orcid-normalize` (README job 2
for ORCID) runs sixth over the ORCID inputs and
`exact-identifiers` (README job 3) seventh over the occurrence lines of `dblp-extract`,
`source-normalize` and `orcid-normalize`. `candidate-blocking` (README job 4) runs eighth over
every curated author-mention and work file of the run (all sources) and is skipped when there is
none; README job 5's three jobs run ninth to eleventh. The run order is `HadoopPipeline.JobNames`
(table in "Job numbering"; review R16 S5-MINOR-4). The manifest stage is `hadoop-ingest`.

```text
curated author-mentions, works (all sources) ──[8 candidate-blocking]──>
                                _work/…/candidate-blocking/blocks/ (candidate-block-v1, input of job 5)
                                + reports oversize-blocks, largest-blocks; rejects
blocks, author-mentions, works, mention-authorships ──[9 candidate-member-join]──> _work members/
  ──[10 candidate-pair-features]──> _work pairs/ ──[11 match-candidates]──>
                                curated/match-candidates/source=scholarchain/snapshot=run-…/run=R/
                                + rejects of each job
```

```text
OpenAlex/Crossref JSON Lines ──[2 source-normalize]──> curated/works/source=openalex|crossref/…,
                                curated/unsupported-identifiers/source=…/…
                                + reports source-field-diagnostics; rejects; rekey records to _work
rekey records ──[3 source-rekey]──> curated/author-mentions, source-work-attributes, venues,
                                institutions, topics, work-topics, source-mention-attributes
                                (source=openalex|crossref/snapshot=S/run=R/) + rejects
```

```text
ORCID summary XML ──[6 orcid-normalize]──> curated/person-records/source=orcid/…,
                                curated/unsupported-identifiers/source=orcid/… + rejects
occurrence lines of dblp-extract, source-normalize, orcid-normalize (_work)
                  ──[7 exact-identifiers]──> curated/exact-identifiers/source=<k>/snapshot=S/run=R/
                                + reports exact-identifier-groups, exact-identifier-conflicts; rejects
```

Work order HP1 adds the two jobs above (README job 2 for ORCID and README job 3; run order 6 and 7,
see "Job numbering"); jobs 1 and 2 also write their records' occurrence lines to `_work/`. In every
diagram of this file the bracketed number is the run order (`HadoopPipeline.JobNames`), not the
README job number (review R16 S5-MINOR-4).

```text
DBLP XML ──[1 dblp-extract]──> curated/works/source=dblp/snapshot=S/run=R/
                                curated/unsupported-identifiers/source=dblp/snapshot=S/run=R/
                                + reports field-diagnostics; rejects; attributes to _work
works (every source), DBLP attributes ──[4 mention-teams]─> curated/mention-teams/…,
                                curated/author-mentions/source=dblp/snapshot=S/…,
                                curated/source-work-attributes/source=dblp/snapshot=S/…
                                + reports oversize-teams, team-stats, team-stats-by-source; rejects
teams    ──[5 mention-pairs]─> curated/mention-authorships/…, curated/mention-pair-candidates/…
                                + rejects
```

The DBLP sections below were written when `mention-teams` and `mention-pairs` ran second and third;
their "job 2" and "job 3" mean those two jobs (by name), not the current run order.

Job 1 of the README is MapReduce job 1 (works with their ordered author mentions embedded in
`WorkRecord.authors`, invalid identifiers, field diagnostics) plus two re-keyings in MapReduce job
2: the standalone `author-mentions` files are re-keyed by `mentionId`, and the
`source-work-attributes` files (P4-l) by `sourceWorkId`, so that the §6.1 line order holds (job 1's
shuffle is keyed by the DBLP record key, which orders works but not `sw1:` IDs). README job 6 is
MapReduce jobs 2 and 3: the shuffle keyed by work (`sw1:`) builds teams, and a second shuffle keyed
by `mentionId` and `pairId` writes authorships and pairs (with `MentionPairs.consolidate`) sorted by
their record keys.

## Mapper and reducer key-value contracts

All map-output keys and values are `Text`. A key is `<tag>\t<parts>`; a value is `K` + a located
record line (`Values.located`, jobs 2 and 3, below), or `J` + an internal envelope (JSON) for
rejects and job 1 records. There is no other value form (review R2-NIT-2: the former `L` form and
`Values.line` are gone). These encodings never leave one job.

| Job | Map input | Map output key → value | Reduce output |
|---|---|---|---|
| 1 `dblp-extract` | `DblpXmlInputFormat`: (record start byte offset, raw record) | `W\t<DBLP key>` → envelope (work line, attributes line, unsupported-identifier lines, diagnostic lines and team signature; or a reject), every snapshot of the key in one reduce call; `R\t<input URI>\t<20-digit offset>` → reject envelope (no readable key) | `works/snapshot=<S>/part-*`, `unsupported-identifiers/snapshot=<S>/part-*`, `source-work-attributes/source=dblp/snapshot=<S>/part-*` (working output for job 2), `field-diagnostics/part-*`, `rejects/part-*` |
| 2 (run order 4 since HP2) `mention-teams` | `TextInputFormat` over the curated works of every source (job 1 and, since HP2, `source-normalize`) and job 1's attributes: (offset, line) | `T\t<sw1>` → work line; `M\t<snapshot>\t<am1>` → AuthorMention line (DBLP works only); `S\t<snapshot>\t<sw1>` → SourceWorkAttributes line; `R\t…` → reject | `mention-teams/part-*`, `author-mentions/snapshot=<S>/part-*`, `source-work-attributes/source=dblp/snapshot=<S>/part-*`, `oversize-teams/part-*`, `team-stats/part-*`, `team-stats-by-source/part-*`, `rejects/part-*` |
| 3 (run order 5 since HP2) `mention-pairs` | `TextInputFormat` over job 2 teams (every source): (offset, MentionTeam line) | `A\t<am1>` → MentionAuthorship line; `P\t<mp1>` → MentionPairCandidate line (n(n-1)/2 per team, generated one at a time); `R\t…` → reject | `mention-authorships/part-*`, `mention-pair-candidates/part-*`, `rejects/part-*` |

Record values of jobs 2 and 3 are `K<input URI>\t<20-digit line offset>\t<record line>`
(`Values.located`), so a reduce-side reject names the file and line it came from.

Job 2 tells its two inputs apart by the driver's input list, not by path text (review R2-NIT-3):
the driver records the qualified URIs of job 1's attribute files under
`scholarchain.hadoop.attribute-input-files`, and a split whose file is on that list is read as
`SourceWorkAttributes`; every other input is a works file. An output root whose path contains
`source-work-attributes` is therefore read correctly (test `RunLayoutSuite` "R2-NIT-3: an output
root whose path contains source-work-attributes gives correct output").

Reduce outputs are written with `MultipleOutputs` into the job's working directory and moved by the
driver into the `CuratedLayout` directories after the job succeeded; `_SUCCESS` is created last in
each destination directory.

## Partition strategy

`StableKeyPartitioner`: partition = FNV-1a 32-bit hash of the UTF-8 bytes of the whole shuffle key,
masked to non-negative, modulo the reduce-task count. The hash depends only on the key bytes, so it
is the same in every JVM and run. Inside one tag the shuffle key determines the record key
one-to-one, so a record key never spans two part files. Hadoop sorts `Text` keys by raw bytes
(byte-wise UTF-8), so each part file is sorted by its record key (§6.1). The reduce-task count is
`HadoopConfig.reduceTasksFor(<job name>)`: `scholarchain.hadoop.job-reduce-tasks.<job>` or else
`scholarchain.hadoop.reduce-tasks`, for job names `dblp-extract`, `mention-teams`,
`mention-pairs` (and every other job name of `HadoopPipeline.JobNames`, including
`orcid-normalize` and `exact-identifiers`). Exceptions: `exact-identifiers` (README job 3)
partitions and groups by `<namespace>:<value>` only (section "Job 3: exact identifiers"); and:
`candidate-blocking` (README job 4) partitions and groups on the shuffle key **without its last
field** (`GroupPrefixPartitioner`, `GroupPrefixComparator`, policy label
`fnv1a32-group-prefix-v1`), a secondary sort that delivers one block per reduce call with its
members sorted by entity ID (section "Job 4" below); README job 5's three jobs use the same
group-prefix partitioner and grouping (section "Job 5" below).

## Record boundaries (job 1 input format)

`DblpRecordScanner` is lexical: every byte position holding `<` + a record element name (`article`,
`inproceedings`, `proceedings`, `book`, `incollection`, `phdthesis`, `mastersthesis`, `www`,
`data`) + space, tab, CR, LF, `>` or `/` starts a record. That test reads only the next 16 bytes, so
every split reader sees the same record starts; a split returns the records that start inside it
and reads past its end to finish the last one. A record ends at its own end tag; without one, at
the next record start, `</dblp` or end of input (`UNCLOSED_RECORD`), or at the byte limit
`scholarchain.hadoop.dblp.max-record-bytes` (default 16 MiB, `OVERSIZE_RECORD`). The scanner
never looks more than 16 bytes ahead: an end tag (`</name`, whitespace, `>`) is consumed byte by
byte and every byte counts against the limit, so an end tag with an unbounded whitespace run ends
as `OVERSIZE_RECORD` at the limit instead of stalling the reader, and an input stream that returns
0 bytes for a non-empty read fails the task (review R1 MAJOR-1). The scanner also has a hard
progress bound (review R2-NIT-5, design (a) of work order B3): every loop iteration of `next()`
reports the byte position to a `ProgressGuard`, and more than `DblpRecordScanner.MaxStalls` (8)
consecutive iterations without progress throw `ScannerStalledException`. A regression that stops
consuming input therefore fails the task, and the test, at once on the caller's thread; the guard
starts no thread, `Future` or process, so nothing can be left running. Tests:
`DblpRecordScannerSuite` "R2-NIT-5: the hard progress bound stops a deliberately spinning loop on
the test thread" (a spinning stub, no production code reverted; asserts no thread of the suite
remains) and "R2-NIT-5: correct scans stay within the bound, also when next() is called after the
end", plus the three "MAJOR-1: …" tests. **Scope of the protection (review R3-MINOR-2, option
"inject"):** the guard is a constructor parameter of `DblpRecordScanner`, and the test "R3-MINOR-2:
every scanner loop reports to the injected guard; at most one stall in a row" injects a recording
guard and asserts that every byte position the scanner consumes (search for a start tag, the
element name, the record body, the end-tag head and the whitespace run inside an end tag) is
reported, and that the longest stall run is 1. So removing the `guard.step` call of any of these
loops fails that test. What is not tested: that the guard's exception actually fires inside a
scanner loop, because a spinning scanner loop cannot be produced without changing production
code; the bound itself is tested on the guard alone (test above). Compressed input (any Hadoop
codec, for example `.gz`) is not split; its record offsets are offsets in the decompressed bytes,
so a `.gz` file gives the same output as the uncompressed file (tested), and its progress is the
compressed bytes consumed over the file length. The XML declaration's encoding must be
UTF-8, ISO-8859-1 (DBLP) or US-ASCII. Known limit: a record start tag inside a comment or CDATA
section would start a rejected record; DBLP has none inside its record list.

## DTD entities, offline

No `dblp.dtd` is in the repository and none is fetched. `DblpEntities` embeds the 252 HTML 4.01
entity names from Python's `html.entities.name2codepoint`, the table `datasets/scripts/parsers.py`
uses, and replaces each by a numeric character reference before the JDK StAX parser runs with DTD
support and external entities disabled. Any other entity name rejects the record
(`UNDEFINED_ENTITY`). Version label `html4-name2codepoint-v1`.

## Field mapping (DBLP record to WorkRecord)

- `sourceRecordId` = `@key` (§2.1 DBLP form, else `MALFORMED_KEY`).
- `workId` (§3.5 default precedence): first DOI `ee` in document order (`https://doi.org/`,
  `https://dx.doi.org/`, http or https) gives `w1:doi:`; else the first arXiv abstract link gives
  `w1:arxiv:`; else `w1:dblp:<key>`. `doi` and `arxivId` hold the first valid values.
- `title` = all inner text of `title` as the XML parser reports it: markup removed, entities
  decoded once, CDATA content kept as text without its wrapper, comments and processing
  instructions dropped. `normalizedTitle` = `TextNormalization.title` of that same text with `&`,
  `<` and `>` escaped as `&amp;`, `&lt;` and `&gt;` (`DblpRecordParser.titleNormalizationInput`),
  so the rule removes no tag and its one decoding pass only restores those characters: markup is
  removed and entities are decoded exactly once, and the normalized title is the normalization of
  the stored title read as literal text (applying `TextNormalization.title` to the stored title
  directly gives the same result only when that text holds no `&`, `<` or `>`; job 4 builds its
  DBLP title keys through the same helper, work order HX7). Work order HX6 (defects D1 and D2 found by TE1b): before it, the rule ran on
  the raw inner XML, so a CDATA title kept the word `cdata` and comment and processing-instruction
  text leaked into `normalizedTitle`. No committed DBLP sample has CDATA, a comment or a
  processing instruction inside a record, and `HX6TitleSuite` checks that every sample title
  normalizes as before, so no sample output changed. Author names, editors, `journal`,
  `booktitle`, `ee`, `url` and `crossref` always used the parser's text and did not have the
  defect (tested in `HX6TitleSuite`).
- `year` = four digits in 1000..9999 (else `MALFORMED_YEAR`); `venueId` = null (no core rule
  derives a DBLP venue key from a record, and none is invented).
- Authors: one `AuthorMention` per `author` in document order; `editor` elements are not team
  members. `rawName` = trimmed text, `normalizedName` = `name-norm-v1`, `orcid` = the normalized
  `@orcid`, no `sourceAuthorIds` (the bulk XML supplies no PID).
- **Invalid `@orcid`** (human decision on review R1 MINOR-4): the publication is kept, the
  mention's `orcid` is null, and the value is preserved as an `UnsupportedIdentifier` (§5.6):
  reason `INVALID_FOR_NAMESPACE`, `coreNamespace` `orcid`, `rawNamespace` `orcid` (the attribute
  name), `rawValue` as read, `fieldPath` `author[i].orcid` (0-based `i` among the `author`
  elements), the work's own DBLP provenance. Written to
  `curated/unsupported-identifiers/source=dblp/snapshot=S/run=R/`, one per retained work's invalid
  ORCID. A blank `@orcid` is not an identifier (core requires a non-blank raw value): it is left
  out and reported as the field diagnostic `BLANK_ORCID`.
- `www` records are not publications and core has no record for them: `UNSUPPORTED_RECORD_TYPE`.

## Source work attributes (job 1, P4-l)

One `SourceWorkAttributes` (CONTRACTS.md §5.7, approved P4-l) per retained work, in
`curated/source-work-attributes/source=dblp/snapshot=S/run=R/`, sorted by `sourceWorkId`. Fields:

- `sourceWorkId` = `sw1:` of (DBLP, key) (no new formula); `sourceRecordId` = key; `workId` = the
  work's `workId`; `recordType` = the record element (`article`, `inproceedings`, …);
- `links` = every `ee` in document order, trimmed, duplicates kept (including the DOI and arXiv
  links the `WorkRecord` holds);
- `url` = the first `url` element as given (a later one is the diagnostic `EXTRA_URL`);
- `venueText` = the `journal` text when it has text, otherwise `booktitle`; never a venue ID;
- `crossrefKey` = `crossref`, in the DBLP key normal form when it is one, else as given;
- `publtype` = `@publtype` as given;
- `sourceModified` = `@mdate` only when it is a valid `YYYY-MM-DD` calendar date (`2026-02-30` is
  not; the same rule as core's validator). A **malformed `mdate`** (human decision on MINOR-4)
  keeps the publication, leaves `sourceModified` null, and writes the field diagnostic
  `MALFORMED_MDATE` (not an `UnsupportedIdentifier`);
- provenance = the work's DBLP provenance.

Each optional value is checked by core's `SourceWorkAttributes` validator on its own; a value core
refuses (for example an `ee` with a space inside) is left out and reported as `INVALID_ATTRIBUTE`,
so one bad link never costs the publication. The complete record is validated again; a failure
there rejects the publication (`SCHEMA_FAILURE`). Job 1 writes the records to its working output;
job 2 re-keys them by `sourceWorkId` (§6.1 order) and writes the curated directory.

## Field diagnostics `field-diagnostic-v1`

**Status: provisionally accepted 2026-11-08** (human decision 5 of the R2 follow-up decisions). The
format and its codes are provisional, not final: a change before Phase 4 acceptance is recorded
here; any new contract or schema needs separate human approval.

A value of a **kept** record that was left out of the curated records. Not a reject (the record is
written and counted as accepted) and not an `UnsupportedIdentifier`. One JSON object per line
(`Json.canonicalLine`), gzip part files under `{root}/reports/hadoop/run=R/field-diagnostics/` with
`_SUCCESS`, in shuffle-key order. When identical copies of one record are merged, every copy read
gets its own line (each names its own input and offset).

| Field | Meaning |
|---|---|
| `format` | always `field-diagnostic-v1` |
| `job` | `dblp-extract` (only job 1 writes diagnostics) |
| `source` | provenance: `SourceType` wire value of the input (`DBLP`) |
| `snapshot` | provenance: snapshot label of the input |
| `runId` | provenance: the run (`run-<uuid>`) |
| `inputUri` | provenance: the qualified URI of the file read |
| `locator` | provenance: `byte-offset=<n>`, the byte position of the record's `<` in the decompressed input |
| `recordId` | the DBLP key (the record was kept, so it is its work's `sourceRecordId`) |
| `code` | one code below |
| `field` | the field, named like `UnsupportedIdentifier.fieldPath` |
| `rawValue` | the value as read, at most 1000 characters |
| `rawValueTruncated` | true when the value was longer |
| `message` | human-readable text (not a stable value) |

| Code | Raised when | `field` values | Tests |
|---|---|---|---|
| `MALFORMED_MDATE` | `@mdate` is not a valid `YYYY-MM-DD` calendar date; `sourceModified` stays null | `mdate` | `DblpRecordParserSuite` "MINOR-4: a malformed or impossible mdate keeps the work, unsets sourceModified, reports it"; `PipelineSuite` "MINOR-4: a malformed mdate keeps the work, unsets sourceModified, writes a diagnostic"; `SnapshotConflictSuite` "field-diagnostic-v1: every code end to end, with provenance and counters" |
| `BLANK_ORCID` | an `author` has an `@orcid` that is empty or only whitespace; the mention's `orcid` stays null | `author[i].orcid` | `DblpRecordParserSuite` "MINOR-4: a blank ORCID attribute is left out and reported as BLANK_ORCID"; `SnapshotConflictSuite` "field-diagnostic-v1: …" |
| `INVALID_ATTRIBUTE` | an optional attribute value is refused by core's `SourceWorkAttributes` validator and left out | `ee[i]`, `url[0]`, `journal`, `booktitle`, `crossref`, `publtype` | `DblpRecordParserSuite` "MAJOR-2: journal before booktitle, duplicate links kept, refused values reported" (`ee[2]`); `SnapshotConflictSuite` "field-diagnostic-v1: …" (`ee[0]`). Not tested per field: `url[0]`, `journal`, `booktitle`, `crossref`, `publtype` (same code path, `keep` in `DblpRecordParser`) |
| `EXTRA_URL` | a second or later `url` element (only the first is the record's `url`) | `url[i]`, `i >= 1` | `DblpRecordParserSuite` "MAJOR-2: journal before booktitle, …"; `SnapshotConflictSuite` "field-diagnostic-v1: …" |

Counters (job 1): `ScholarChain.FieldDiagnostic` / `<code>` per diagnostic line, and
`ScholarChain.Output` / `FIELD_DIAGNOSTICS` for all lines. A diagnostic never changes
`ACCEPTED_RECORDS` or `REJECTED_RECORDS`.

## Duplicate-key policy `dblp-duplicate-key-v1` and snapshot conflicts `dblp-snapshot-conflict-v1`

Job 1 groups records by DBLP key, every snapshot of the run together. Per snapshot: one record is
written or rejected. Several records whose decoded raw text is identical (SHA-256) and valid: one
work is written, `DUPLICATE_RECORDS` += copies - 1. Otherwise every record of the key in that
snapshot is rejected: valid ones with `DUPLICATE_KEY_CONFLICT` (`CONFLICT_RECORDS`), invalid ones
with their own reason. No record is chosen by input order.

Across snapshots (review R1 MINOR-3): a source work (`sw1:` is snapshot-independent) has one
`MentionTeam` in the run. When the works retained in two or more snapshots would give different
teams (their work ID, year or author count differ), every copy in every snapshot is rejected with
`SNAPSHOT_CONFLICT` and counted in `CONFLICT_RECORDS`: no work, mentions, attributes or
unsupported identifiers are written for that key, so **no work is written without its team** and
no team without its works. Retained copies that agree on the team are written per snapshot and their
teams merged in job 2 (provenance union). In jobs 2 and 3, records with one key (a source work read
from two snapshots, or one pair or mention read twice) must be equal except provenance, whose
`sourceRecordIds` and `upstreamSnapshots` are unioned and sorted with core's public
`PairConsolidation.mergeProvenance` (§4.3, §4.5); any other difference is a `RECORD_CONFLICT`
reject (a safety net after job 1's check).

### `dblp-snapshot-conflict-v1`: codes, fields, provenance, counters, tests

**Status: provisionally accepted 2026-11-08** (human decision 4 of the R2 follow-up decisions
approved the policy, reject every conflicting copy across snapshots, provided each conflict is
recorded with provenance and unrelated records are not silently discarded; it stays provisional
together with the diagnostics, not final).

Each conflicting copy is one `reject-v1` line in `{root}/rejects/dblp-extract/run=R/`:

| Code | Raised when | Fields of the reject line | Counters | Tests |
|---|---|---|---|---|
| `SNAPSHOT_CONFLICT` | job 1: the retained works of one DBLP key in two or more snapshots of the run would give different teams (work ID, year or author count differ); every copy in every snapshot | `format` `reject-v1`, `job` `dblp-extract`, `reasonCode`, `reason`, `recordId` (the key), `excerpt`, `excerptTruncated`; provenance per copy: `source` (`DBLP`), `snapshot` (the copy's own), `runId`, `inputUri` (the copy's file), `locator` `byte-offset=<n>` (the copy's record start) | `REJECTED_RECORDS`, `CONFLICT_RECORDS`, `ScholarChain.RejectReason` / `SNAPSHOT_CONFLICT`, each +1 per copy; `INPUT = ACCEPTED + REJECTED + DUPLICATE` holds | `SnapshotConflictSuite` "snapshot conflict (human decision 4): every copy of K is rejected with provenance; U is unchanged; counters balance" (K conflicts, U does not: U's works, mentions, attributes, team, authorships and pairs equal a run without K); `PipelineSuite` "MINOR-3: a key whose snapshots disagree is rejected everywhere; every work has its team" |
| `RECORD_CONFLICT` (safety net) | jobs 2 and 3: two lines with one record key differ other than in provenance | as above, with `locator` `line-offset=<n>` and provenance of the line's own file | `REJECTED_RECORDS`, `CONFLICT_RECORDS`, `ScholarChain.RejectReason` / `RECORD_CONFLICT` | `RunLayoutSuite` "R2-NIT-4: rejects of jobs 2 and 3 carry the real input URI, line offset, source, snapshot"; `PairsAndKeysSuite` "merging a team read from two snapshots unions upstream snapshots; a difference conflicts"; `RejectProvenanceSuite` "a reduce-side conflict reject carries the URI and offset where the line was read" |

No record of a conflicting key is written to `curated/` (no work, mention, attributes, unsupported
identifier, team, authorship or pair); records of other keys are unaffected.

## Oversize teams (P4-9)

A team with more authors than `oversize-team-threshold` is counted (`OVERSIZE_AUTHOR_TEAM`) and
listed in `reports/hadoop/run=R/oversize-teams/` (`oversize-team-v1`: source work, work ID, record
key, team size, pair count, threshold). All of its pairs are emitted. Since work order HP2 the
same policy applies to OpenAlex and Crossref teams, counted per source in
`ScholarChain.TeamsBySource` (`<SOURCE>:OVERSIZE_AUTHOR_TEAM`).

## Counters

Group `ScholarChain`: `INPUT_RECORDS`, `ACCEPTED_RECORDS`, `REJECTED_RECORDS`, `DUPLICATE_RECORDS`,
`CONFLICT_RECORDS`, `OVERSIZE_BLOCK` (oversize blocks of `candidate-blocking`; 0 in the other
jobs), `OVERSIZE_AUTHOR_TEAM`,
`EMITTED_PAIRS`, `MISSING_KEY`, `SCHEMA_FAILURE` (for jobs 4 and 5, `EMITTED_PAIRS` and
`CONFLICT_RECORDS` are defined per job in "Job 5 … Counters"). For job 1, `INPUT = ACCEPTED + REJECTED +
DUPLICATE` (a record with a field diagnostic or an unsupported identifier is accepted). Job 2's
`INPUT_RECORDS` counts works lines and attributes lines. Further groups: `ScholarChain.RejectReason`
(one counter per reason code), `ScholarChain.Output` (records per output: `WORK_RECORDS`,
`UNSUPPORTED_IDENTIFIERS`, `FIELD_DIAGNOSTICS`, `AUTHOR_MENTIONS`, `SOURCE_WORK_ATTRIBUTES`,
`MENTION_TEAMS`, `MENTION_AUTHORSHIPS`, `MENTION_PAIR_CANDIDATES`, `OVERSIZE_TEAM_REPORT_LINES`,
`PAIRS_EXPANDED_BEFORE_CONSOLIDATION`), `ScholarChain.FieldDiagnostic` (one counter per diagnostic
code), `ScholarChain.DblpRecordType`, `ScholarChain.Links`, `ScholarChain.TeamSize` (histogram
buckets), and since work order HP2 `ScholarChain.TeamsBySource` (`<SOURCE>:<name>` per dataset
source for the team jobs) and the `source-rekey` outputs `WORK_TOPICS`,
`SOURCE_MENTION_ATTRIBUTES`.

**Counters that are 0 are mostly absent (work order HX4, review R20 W4).** Hadoop reports a
counter only when a task created it, and most job code increments a counter only when the value is
not 0. So a job's counter listing (`counters.json`, the run summary, an acceptance summary) holds
every counter that was incremented, plus the `ScholarChain` standard counters above, which the
driver always fills in (0 when absent; `Counters.Required`). Any other counter that is missing
from a listing has the value 0. `JobReport.counter` returns 0 for a missing counter, and that is
how the tests read them. A listing called "complete" means complete in this sense.

## Reject format `reject-v1`

One JSON object per line (`Json.canonicalLine`), gzip part files under
`{root}/rejects/{job}/run=R/` with `_SUCCESS`: `format` (`reject-v1`), `job`, `source`, `snapshot`,
`runId`, `inputUri`, `locator` (`byte-offset=<n>` in the XML jobs `dblp-extract` and
`orcid-normalize`, `line-offset=<n>` in every JSON Lines job; there is no other locator form,
review R2-NIT-1, R16 S5-NIT-1), `recordId` (raw key or null), `reasonCode`, `reason` (not masked;
ORCID XML parse and name errors use fixed texts, R16 S1-2), `excerpt` (at most 240 characters
from the start of the raw record; never abstract text; for `orcid-normalize` the record with names
and other free text masked first, "ORCID normalizer"), `excerptTruncated`. Lines are in
shuffle-key order.

Both locators are byte offsets into the **decompressed** input (review R2-NIT-6): `byte-offset=`
is the position of the record's `<` (job 1's scanner counts decompressed bytes), and
`line-offset=` is the `TextInputFormat` key, the position of the first byte of the line in the
decompressed stream (inputs of jobs 2 and 3 are gzip files, which are not split). It is not a line
number. Test: `RunLayoutSuite` "R2-NIT-4: …" reads the byte at each reported offset of a gzip
file and finds the rejected line there.

In jobs 2 and 3, `inputUri` is the file the line was read from, `locator` its `line-offset=<n>`,
and `source` and `snapshot` come from the `source=` and `snapshot=` segments of that file's path
(`DBLP` and the snapshot label for works and attributes; `SCHOLARCHAIN` and `run-<uuid>` for
teams), also for a line that cannot be parsed (review R1 MINOR-2). Pipeline-level test (review
R2-NIT-4): `RunLayoutSuite` "R2-NIT-4: rejects of jobs 2 and 3 carry the real input URI, line
offset, source, snapshot"; unit tests in `RejectProvenanceSuite`.

**Version note (human decision on R2-MINOR-2, 2026-11-08).** The label stays `reject-v1`. Its code
set was finalized before any release: no `reject-v1` output was released or consumed outside this
repository, and the earlier code set exists only in the unaccepted local checkpoint commit
`b58a0e9` (evidence: `docs/agent-runs/phase-04/reject-v1-compatibility-findings.md`). From Phase 4
acceptance on, any incompatible change to the codes or fields requires `reject-v2` or a later
label, and `reject-v1` lines stay readable.

Reason codes: `UNCLOSED_RECORD`, `OVERSIZE_RECORD`, `UNDEFINED_ENTITY`, `XML_PARSE_ERROR`,
`MISSING_KEY`, `MALFORMED_KEY`, `UNSUPPORTED_RECORD_TYPE`, `MALFORMED_YEAR`, `EMPTY_AUTHOR`,
`MISSING_TITLE`, `UNNORMALIZABLE_TITLE` (chosen by the failing step, not by message text),
`SCHEMA_FAILURE`, `DUPLICATE_KEY_CONFLICT`, `SNAPSHOT_CONFLICT`, `RECORD_CONFLICT`; job 2's codes
(below); and, additive in HP1 before Phase 4 acceptance, `RECORD_PATH_MISMATCH` and
`NAME_NOT_PUBLIC` (`orcid-normalize`, "ORCID normalizer" below). Retired by
the MINOR-4 decision: `MALFORMED_MDATE` and `INVALID_ORCID` no longer reject a record (see field
diagnostics and unsupported identifiers above).

## Job 2: external source normalization (README Phase 4 job 2; OpenAlex and Crossref)

"Job 2" here is README job 2. It is two MapReduce jobs, `source-normalize` and `source-rekey`
(distinct from the internal `mention-teams` stage). Inputs: OpenAlex works and Crossref works in
JSON Lines, one object per line, gzip accepted (`TextInputFormat`; a `.gz` file is not split and
its offsets are decompressed bytes). Blank lines are not records and are not counted. Code:
`source/OpenAlexNormalizer.scala`, `source/CrossrefNormalizer.scala`, `source/SourceRecords.scala`,
`jobs/SourceNormalizeJob.scala`, `jobs/SourceRekeyJob.scala`. Only core contracts are used; no
core, contract or stable-ID change.

### Key-value contracts and partitions

| Job | Map input | Map output key → value | Reduce output |
|---|---|---|---|
| `source-normalize` | `TextInputFormat`: (line offset, line); source from the driver's list (`scholarchain.hadoop.input-sources`), snapshot from `scholarchain.hadoop.input-files`; an unlisted file fails the task | `W\t<SOURCE>\t<sourceRecordId>` → envelope (work line, unsupported-identifier lines, re-keyed records `<record type>\t<line>`, diagnostic lines, not-preserved counts per field pattern, team signature; or a reject of a record whose key is valid); `R\t<input URI>\t<20-digit offset>` → reject envelope (no valid key) | `works/source=<k>/snapshot=<S>/part-*`, `unsupported-identifiers/source=<k>/snapshot=<S>/part-*`, `rekey/<record type>/source=<k>/snapshot=<S>/part-*` (working), `field-diagnostics/part-*`, `rejects/part-*` |
| `source-rekey` | `TextInputFormat` over the `rekey/…` files; record type from the driver's list (`scholarchain.hadoop.rekey-input-types`), never from path text | `<record type>\t<SOURCE>\t<snapshot>\t<record key>` → located line (`Values.located`); `R\t…` → `SCHEMA_FAILURE` reject | `<record type>/source=<k>/snapshot=<S>/part-*`, `rejects/part-*` |

Partitions: `StableKeyPartitioner` (FNV-1a of the whole shuffle key), reduce tasks
`HadoopConfig.reduceTasksFor("source-normalize" | "source-rekey")`. Inside one output directory
the shuffle-key prefix is constant, so each part file is sorted by its record key (§6.1): works by
`sourceRecordId`; unsupported identifiers by `<sourceRecordId> <fieldPath>` (one record's are sorted
by field path, and no normalized source record ID contains a character at or below the space);
author mentions by `mentionId`; attributes by `sourceWorkId`; venues, institutions, topics by ID.

### Duplicate and conflict policy (`source-duplicate-key-v1`, `source-snapshot-conflict-v1`)

The DBLP rules, reused (`KeyPolicy.decide`): per (source, `sourceRecordId`) and snapshot, records
whose raw lines are identical (SHA-256 of the line) and valid are one record (`DUPLICATE_RECORDS`
+= copies - 1); otherwise every copy is rejected, valid ones with `DUPLICATE_KEY_CONFLICT`
(`CONFLICT_RECORDS`), invalid ones with their own reason. Case-variant Crossref DOIs share one
`sourceRecordId` (the lower-cased DOI), so they meet here: the fixture's two `…-p4-0022` records
differ (titles) and both are rejected. Across snapshots: retained copies whose work ID, year or
author count differ are all rejected with `SNAPSHOT_CONFLICT`. In `source-rekey`, copies of one
record key (for example one OpenAlex institution embedded in many works) must be identical: they
are merged (`DUPLICATE_RECORDS`); a difference rejects every copy with `RECORD_CONFLICT`.

### Field mapping, OpenAlex (`openalex-works-v1`)

- Checks, in order (first failure decides the reject code): JSON (`MALFORMED_JSON`); an object
  (`NOT_AN_OBJECT`); `id` a string (`MISSING_KEY`) and an OpenAlex `W` ID (`MALFORMED_KEY`); `doi`
  (else `ids.doi`) valid under core's DOI rule (`MALFORMED_DOI`: the DOI decides the work ID, so
  the record is not kept under another one); `authorships` a list of objects
  (`MALFORMED_AUTHORS`), each with a name (`EMPTY_AUTHOR`); a title (`MISSING_TITLE`,
  `UNNORMALIZABLE_TITLE`); `publication_year` an integer in 1000..9999 or absent
  (`MALFORMED_YEAR`); `type` (`MISSING_RECORD_TYPE`); core validation (`SCHEMA_FAILURE`).
- `WorkRecord`: `sourceRecordId` the bare `W…`; `workId` by §3.5 order: `w1:doi:` when a DOI
  exists, else `w1:openalex:W…`; `title` = `title`, else `display_name`; `venueId` =
  `vn1:openalex:S…` of `primary_location.source.id`; `arxivId` null; `abstractTextRef` (§5.4) =
  reference to `abstract_inverted_index` of the input file read, set only when that field is a
  non-empty object (never the text).
- `AuthorMention` per authorship, in order: `rawName` = `raw_author_name`, else
  `author.display_name`; `orcid` = `author.orcid`, else `raw_orcid`, when valid; `sourceAuthorIds`
  = the `openalex` **A** ID of `author.id` only (another entity letter is a field diagnostic,
  not an ID); `institutionIds` = `in1:openalex:I…` of `institutions[].id`, distinct, in order.
- `Venue` (from `primary_location.source`: `vn1:openalex:S…`, `display_name`, `type` mapped
  journal→`JOURNAL`, conference→`CONFERENCE`, repository→`REPOSITORY`, book series and ebook
  platform→`BOOK`, else `OTHER`); `Institution` (`in1:openalex:I…`, `display_name`, `country_code`
  when ISO alpha-2 upper case); `Topic` (`topics[]` and `primary_topic`: `tp1:openalex:T…`,
  `display_name`, `parentTopicId` null). Each has `externalIds` = its own `openalex` ID and the
  OpenAlex provenance of that entity's own record ID (`S…`, `I…`, `T…`, a valid OpenAlex normal
  form), so the copies embedded in different works are identical and merge. An entity without a
  name gets no record (`ENTITY_WITHOUT_NAME`); its ID stays on the work or mention.
- `SourceWorkAttributes`: `recordType` = `type`; `links` = `landing_page_url`, `pdf_url` of each
  `locations[]` entry in order (else of `primary_location`); `url` = `id`; `venueText` =
  `primary_location.source.display_name`; `sourceModified` = the date of `updated_date`;
  `crossrefKey`, `publtype` null.
- **`rawNamespace` (CONTRACTS.md §5.6, review R5-MINOR-3):** the label exactly as the source gives
  it (an `ids` key, a Crossref `relation` or `affiliation` `id-type`, the `<prefix>` of an OpenAlex
  location `id`); when the source gives none, the **name of the field that holds the value**: the
  last `.`-separated segment of `fieldPath` without its `[i]` parts (`referenced_works[3]` →
  `referenced_works`, `…lineage[2]` → `lineage`, `…observed_orcids[1]` → `observed_orcids`,
  `authorships[0].author.id` → `id`, `institutions[0].id` → `id`, `raw_orcid` → `raw_orcid`,
  `topics[0].subfield.id` → `id`). Tests: `SourceR5Suite` "R5-MINOR-3: …", `SourceR4Suite`,
  `SourceNormalizerSuite`.
- `UnsupportedIdentifier` (§5.6): every `ids` key except `openalex` and `doi` (`mag`, `pmid`,
  `pmcid`, unknown keys such as the synthetic `semantic_scholar_style` with a `CorpusId:` value,
  `UNSUPPORTED_NAMESPACE`, label = the key); `topics[i].subfield.id`, `.field.id`, `.domain.id`
  (non-`T` hierarchy IDs, label `id`); `institutions[j].ror`; the `issn_l` and `issn[k]` of
  `primary_location.source` **and of every `locations[k].source`** (no ISSN namespace; a location
  that repeats the primary source repeats its records, each at its own path); publisher `P` IDs in
  `host_organization` and `host_organization_lineage[k]` of those sources; `concepts[i].id`
  (`C` IDs, label `id`) and `concepts[i].wikidata`; every non-OpenAlex ID member of `funders[i]`
  and `awards[i]` (funder `F` IDs, award `G` IDs, `ror`, `funder_award_id`, `funder_id`; label =
  the key); a location `id` whose prefix is not a core namespace (`pmh:oai:…`, label `pmh`); invalid
  values in a core namespace (an ORCID with a bad check character, a malformed OpenAlex ID, a
  location or award `doi` that fails core's DOI rule) as `INVALID_FOR_NAMESPACE`. An invalid ORCID
  keeps the work (`orcid` null), as job 1 does.
- Identifier-bearing fields no record holds (review R4-MAJOR-1), all optional: `referenced_works[]`,
  `related_works[]` (other works' `W` IDs), `authorships[].institutions[].lineage[]`,
  `authorships[].affiliations[].institution_ids[]` (`I` IDs), `authorships[].author.observed_orcids[]`,
  `locations[].source.id` (`S` IDs), and `ids.<key>` whose key is a core namespace other than
  `openalex`/`doi` (for example `ids.arxiv`); review R5-MAJOR-1 adds `corresponding_author_ids[]`
  (`A`), `corresponding_institution_ids[]` (`I`), `primary_location.doi`, `locations[].doi`,
  `primary_location.id`, `locations[].id` (a DOI, written `doi:10.…`), valid core OpenAlex IDs (for
  example an institution `I` ID of a repository) in `host_organization` and
  `host_organization_lineage[]`, and valid core-namespace values in any ID member of `funders[]`
  and `awards[]` (for example a funder `doi`). An invalid value is an `INVALID_FOR_NAMESPACE`
  unsupported identifier; a valid one is reported and counted (see "Source fields not preserved");
  a valid value the record already holds (the mention's own institution in `lineage` or
  `institution_ids`, its own ORCID in `observed_orcids`, the venue's `S` ID in `locations`, a
  mention's `A` or `I` ID in `corresponding_*_ids`, the work's own DOI in a location `doi` or `id`)
  is not reported; an ID of another entity type is `WRONG_ENTITY_LETTER`. ID members of a
  `funders[]` or `awards[]` entry: `id`, any key ending in `_id` or `_ids`, `ror`, `wikidata`,
  `issn`, `issn_l`, and any core namespace key; names and amounts are not identifiers. A location
  `id` is `<prefix>:<value>` (not a URL): the prefix is the source's label (`doi` → DOI rule, `pmh`
  → `UNSUPPORTED_NAMESPACE`); without a prefix, a valid DOI is a DOI and anything else is
  `UNSUPPORTED_NAMESPACE` labelled `id`.
- Work order C5 (review R6-MAJOR-1), all optional: `volume.id` (the parent work's `W` ID, another
  work: `RELATED_WORK_ID_NOT_PRESERVED`, counter `volume.id`; equal to `id` is held; another
  letter is `WRONG_ENTITY_LETTER`); `best_oa_location` read exactly like a `locations[]` entry
  (`doi`, `id`, `source.id`, `source.issn_l`, `source.issn`, host organizations; counted under the
  `locations[].doi`, `locations[].id`, `locations[].source.id` counters; its `landing_page_url` and
  `pdf_url` are excluded copies, see "Generic backstop"); the work-level `institutions[]` (`id` and
  `lineage[]`: valid `I` IDs no mention holds are `SUPPORTED_ID_NOT_PRESERVED`, counter
  `institutions[].*`; `ror` `UNSUPPORTED_NAMESPACE` label `ror`). A non-object `volume` or
  `best_oa_location` is `UNEXPECTED_SHAPE`. Test: `SourceC5Suite` "C5 item 2 (R6-MAJOR-1)
  OpenAlex: …".
- **Path segments `path-segment-v1` (work order C5, review R6 NIT-1).** A JSON member name that
  becomes a `fieldPath` segment (`ids.<key>`, `funders[i].<key>`, `awards[i].<key>`, Crossref
  `relation.<type>`, and every segment of a backstop field) is encoded: each whitespace character
  (Java `isWhitespace` or `isSpaceChar`), ISO control character, `%`, `.`, `[` and `]` becomes
  `%XX` per UTF-8 byte (upper-case hex); every other character is kept. So `ids["pm id"]` is
  `ids.pm%20id`, `ids["a.b"]` is `ids.a%2Eb`, and a key with whitespace no longer makes core reject
  the `fieldPath` (which turned the whole work into `SCHEMA_FAILURE`). The field-name label
  (`rawNamespace` without a source label) decodes the segment; a blank label (an empty or
  whitespace-only key) falls back to the name of the holding field (`ids` for `ids[""]`, and,
  since review R7-NIT-1, also `ids` for `ids[" "]`, path `ids.%20`, which gave `ids.%20` before).
  Tests: `SourceC5Suite` "C5 item 4 (NIT-1): …", `SourceR7Suite` "R7-NIT-1: …".

### Field mapping, Crossref (`crossref-works-v1`)

- Checks, in order: JSON; object; `DOI` a string (`MISSING_KEY`) valid under core's DOI rule
  (`MALFORMED_KEY`); `author` a list of objects (`MALFORMED_AUTHORS`) whose names compose
  (`EMPTY_AUTHOR`); `title` a list (`MALFORMED_TITLE`) with text in `title[0]` (`MISSING_TITLE`,
  `UNNORMALIZABLE_TITLE`); year `issued.date-parts[0][0]`, else `published` (`MALFORMED_YEAR`);
  `type` (`MISSING_RECORD_TYPE`); core validation.
- `WorkRecord`: `sourceRecordId` = `doi` = the normalized DOI; `workId` = `w1:doi:<DOI>`;
  `venueId` null (no core rule derives a venue ID from `container-title` or an ISSN; none is
  invented); `arxivId` null; `abstractTextRef` = reference to `abstract` when it has text.
- **`rawName` (`crossref-raw-name-v1`):** `name` (organisational authors) when it has text;
  otherwise `given` + one space + `family`, each stripped, when both have text; otherwise `family`
  alone; `given` alone or nothing is `EMPTY_AUTHOR`. `orcid` = `ORCID` when valid.
  `sourceAuthorIds`, `institutionIds` empty: Crossref affiliations can carry IDs
  (`affiliation[].id[]`, for example a ROR ID with `id-type` `ROR`), but no core namespace holds a
  ROR ID and no core rule derives an `in1:` institution ID from one, so they are preserved as
  unsupported identifiers (below), not linked (review R5-MAJOR-1; the Phase 3 real samples carry
  empty `affiliation` lists).
- `SourceWorkAttributes`: `recordType` = `type`; `links` = `link[].URL`; `url` = `URL`;
  `venueText` = `container-title[0]`; `sourceModified` = the date of `deposited.date-time`.
- `UnsupportedIdentifier`: `alternative-id[i]` (label `alternative-id`), `ISSN[i]`, `ISBN[i]`,
  `relation.<type>[i].id` whose `id-type` is not a core namespace (for example `uri`), and invalid
  values (`author[i].ORCID`, a relation DOI or arXiv ID that fails its rule, a `reference[i].DOI`,
  `update-to[i].DOI` or `funder[i].DOI` that fails core's DOI rule) as `INVALID_FOR_NAMESPACE`.
  Review R5-MAJOR-1, all optional: `<role>[i].affiliation[j].id[k].id` for `author`, `editor`,
  `chair` and `translator` (label = its `id-type`, for example `ROR` → `UNSUPPORTED_NAMESPACE`;
  without `id-type`, and for a plain string entry `…id[k]` or a single string `…id`, label `id`;
  an entry object without `id` is `UNEXPECTED_SHAPE`), and `editor[i].ORCID`, `chair[i].ORCID`,
  `translator[i].ORCID` (invalid → `INVALID_FOR_NAMESPACE`, label `ORCID`; valid and not an author
  mention's ORCID → `SUPPORTED_ID_NOT_PRESERVED`, counted).
- **`relation` DOI and arXiv IDs are never `WorkRecord.arxivId` or `doi`:** they name another
  work. A **valid** one cannot be an `UnsupportedIdentifier` (§5.6 rejects a value that
  normalizes), so it is **not preserved** in curated output; it is reported in
  `source-field-diagnostics` as `RELATED_WORK_ID_NOT_PRESERVED`, pending contract decision (a)/(h).
  The same holds for valid `reference[].DOI` (cited works; the Phase 3 samples strip `reference`,
  real data carries it), `update-to[].DOI` (updated works) and, as `SUPPORTED_ID_NOT_PRESERVED`,
  `funder[].DOI` (funder registry DOIs). A reference without a `DOI` is normal and not reported.
- Work order C5 (review R6-MAJOR-1), all optional, through the existing collector paths:
  - `update-policy`: the DOI of the publisher's update (Crossmark) policy, **not a work identity**.
    Chosen routing: a valid DOI is **counted as not preserved** (`SUPPORTED_ID_NOT_PRESERVED`,
    counter `update-policy`); a value that fails core's DOI rule is `INVALID_FOR_NAMESPACE`
    (`doi`, label `update-policy`).
  - `assertion[i].value`, `.URL`, `.explanation.URL`: read; a value that normalizes under a core
    namespace by shape (DOI, ORCID, arXiv, OpenAlex URL) is `SUPPORTED_ID_NOT_PRESERVED` (counter
    `assertion[].*`); another identifier-shaped value (for example a ROR URL) is
    `UNSUPPORTED_NAMESPACE` labelled with the field name; anything else (dates, labels, policy
    page URLs) is not an identifier.
  - `funder[i].award[k]` (award numbers) and `reference[i].ISSN`, `reference[i].ISBN`:
    `UNSUPPORTED_NAMESPACE`, label = the field name. Review R7-NIT-3
    (`Collector.shapedOrUnlabelled`): a value that normalizes under a core namespace by shape (for
    example a DOI in `award`) is routed there instead: valid → `SUPPORTED_ID_NOT_PRESERVED`
    (funder, counted `funder[].DOI`) or `RELATED_WORK_ID_NOT_PRESERVED` (reference, counted
    `reference[].DOI`); every other value stays `UNSUPPORTED_NAMESPACE` (unlike `shaped`, which
    would drop a value that is not identifier-shaped). The same applies to
    `clinical-trial-number[i].clinical-trial-number` (counted `clinical-trial-number[].*`). Test:
    `SourceR7Suite` "R7-NIT-3: …".
  - `clinical-trial-number[i].clinical-trial-number` (`UNSUPPORTED_NAMESPACE`) and
    `clinical-trial-number[i].registry` (a registry DOI: valid → `SUPPORTED_ID_NOT_PRESERVED`,
    counter `clinical-trial-number[].*`).
  - A nested list inside `affiliation[j].id` (`…id[k]` is itself a list) is `UNEXPECTED_SHAPE`
    and not read (review R6 NIT-3, the `scalars` contract).
  Tests: `SourceC5Suite` "C5 item 2 (R6-MAJOR-1) Crossref: …", "C5 item 5 (NIT-3): …".

### Rejects, diagnostics, counters, outputs

- Rejects: `reject-v1` in `{root}/rejects/source-normalize/run=R/` and
  `{root}/rejects/source-rekey/run=R/`, `locator` `line-offset=<n>` (byte offset of the line in
  the decompressed input). New reason codes (additive, before Phase 4 acceptance): `MALFORMED_JSON`,
  `NOT_AN_OBJECT`, `MALFORMED_DOI`, `MALFORMED_AUTHORS`, `MALFORMED_TITLE`, `MISSING_RECORD_TYPE`;
  reused: `MISSING_KEY`, `MALFORMED_KEY`, `EMPTY_AUTHOR`, `MISSING_TITLE`, `UNNORMALIZABLE_TITLE`,
  `MALFORMED_YEAR`, `SCHEMA_FAILURE`, `DUPLICATE_KEY_CONFLICT`, `SNAPSHOT_CONFLICT`,
  `RECORD_CONFLICT`. **The excerpt never holds abstract text under an abstract key**
  (`JsonExcerpt`, review R4-MAJOR-3): a line that parses (object, array or scalar) is re-rendered
  with every `abstract` and `abstract_inverted_index` member removed **at any depth**, in objects
  and in arrays (an enveloped `{"message":{…}}`, an `{"items":[…]}` page, a top-level array; keys
  are compared after JSON unescaping and after Java's Unicode lower-casing with `Locale.ROOT`
  (`toLowerCase`), so `"abstract"`, `"Abstract"` and `"ABSTRACT_Inverted_Index"` are removed too;
  review R5-MINOR-2), then cut to 240 characters. A line that does not parse is cut before the
  earliest of the first `abstract` (case-insensitive **with Java's per-character Unicode case
  folding**, `String.regionMatches(true, …)`, not only ASCII: for example `abſtract` with a long s
  also matches, which only cuts earlier; review R6 NIT-2;
  **quoted or not**: a double-quoted, single-quoted or unquoted key is cut; review R5-MINOR-2) and
  the first `\u` escape, then to 240 characters. **Residual (exact):**
  in an unparsable line, abstract text under a key that does not contain the letters `abstract`
  in any case (for example a `summary`) is not recognised; a key spelled with an escape other
  than `\u` is not JSON. Tests: `SourceR4Suite` "R4-MAJOR-3: …" (both paths), `SourceR5Suite`
  "R5-MINOR-2: …" and `SourceJobPolicySuite` "R4-MAJOR-3 job 2: …" (reject lines the job writes).
- **No abstract text in a reject reason or a diagnostic `rawValue` (review R5-MINOR-1).** Every
  raw JSON rendering that reaches a `reason` or a `rawValue` (an `UNEXPECTED_SHAPE` subtree, a
  non-string `doi`, `authorships`, `author`, `title` or `type` in a reject reason) is rendered after
  the same strip of abstract members at any depth (`J.raw`, `J.json`). The `MALFORMED_JSON` reason
  is fixed text with the parser's position only (`not valid JSON (parse error at character N)`, or
  `not valid JSON (incomplete or unreadable input)` for truncated input); the parser's message,
  which can quote input, is never used. Tests: `SourceR5Suite` "R5-MINOR-1: …".
- Field diagnostics: `field-diagnostic-v1`, `job` `source-normalize`, in
  `{root}/reports/hadoop/run=R/source-field-diagnostics/`; codes `BLANK_IDENTIFIER`,
  `WRONG_ENTITY_LETTER`, `IDENTIFIER_DIFFERS`, `SUPPORTED_ID_NOT_PRESERVED`,
  `RELATED_WORK_ID_NOT_PRESERVED`, `UNEXPECTED_SHAPE`, `ENTITY_WITHOUT_NAME`,
  `INVALID_COUNTRY_CODE`, `MALFORMED_SOURCE_DATE`, `INVALID_ATTRIBUTE` (provisional, like job 1's),
  `UNROUTED_IDENTIFIER_FIELD` (work order C5, see "Generic backstop" below).
  - `MALFORMED_YEAR` reject reason (review R6-MINOR-1): the raw year value (OpenAlex
    `publication_year`, Crossref `issued`/`published` `date-parts[0][0]` or a malformed
    `date-parts` subtree) is rendered with abstract members removed at any depth and cut to 80
    characters. Test: `SourceC5Suite` "C5 item 3 (R6-MINOR-1): …".
  - `BLANK_IDENTIFIER`: an identifier field holds an empty or whitespace-only string; one per
    value, `field` = its path.
  - `IDENTIFIER_DIFFERS`: a second copy of an own identifier (`ids.openalex`, `ids.doi`,
    `raw_orcid`) differs from the one used; one per value.
  - `SUPPORTED_ID_NOT_PRESERVED` and `RELATED_WORK_ID_NOT_PRESERVED`: valid identifiers that no
    record holds (the first for identifiers of this work's entities or of funders, the second for
    other works' IDs). **One diagnostic per record and field pattern** (every `[<index>]` of the
    path becomes `[]`, for example `referenced_works[]`, `relation.has-preprint[].id`); `rawValue`
    lists the raw values in the order read as **one JSON array of strings** (`["W1","W3"]`, review
    NIT-1), so a value that contains a space, a comma or a quote stays unambiguous; it is cut at
    1000 characters (`rawValueTruncated` = true, after which it is no longer complete JSON), and
    `message` starts with the number of values. So a work with 300 `referenced_works` gives one
    bounded line, and the full count is kept in the counters below (test: `SourceJobPolicySuite`
    "R5-MINOR-4 job 2: …").
  - `UNEXPECTED_SHAPE` (review R4-NIT-2): a field that holds identifiers has an unexpected JSON
    shape and is not read: a non-object `relation` or `ids`, a non-list `relation.<type>`,
    `referenced_works`, `lineage` and so on, a `relation` entry without a text `id-type` and an
    `id`, a non-object `institutions`, `affiliations`, `locations`, `reference`, `update-to` or
    `funder` entry; review R5-MAJOR-1 adds a non-object `primary_location`, a non-object
    `funders`, `awards`, `concepts`, `editor`, `chair`, `translator` or `affiliation` entry, an
    object or nested list where an identifier value is expected (for example `issn`,
    `host_organization_lineage[k]`, a funder `ror`, an affiliation `id`), and a Crossref affiliation
    `id` entry object without `id`.
- Counters (`ScholarChain`): `INPUT_RECORDS`, `ACCEPTED_RECORDS`, `REJECTED_RECORDS`,
  `DUPLICATE_RECORDS`, `CONFLICT_RECORDS`, `MISSING_KEY`, `SCHEMA_FAILURE`; for
  `source-normalize` `INPUT = ACCEPTED + REJECTED + DUPLICATE`, for `source-rekey` `INPUT =
  ACCEPTED + DUPLICATE + REJECTED`. `ScholarChain.SourceRecords` / `OPENALEX`, `CROSSREF` (input
  lines per source); `ScholarChain.Output` / `WORK_RECORDS`, `UNSUPPORTED_IDENTIFIERS`,
  `FIELD_DIAGNOSTICS`, `ABSTRACT_REFS` (job 4) and `AUTHOR_MENTIONS`, `SOURCE_WORK_ATTRIBUTES`,
  `VENUES`, `INSTITUTIONS`, `TOPICS` (job 5); `ScholarChain.RejectReason`,
  `ScholarChain.FieldDiagnostic` per code.
- `ScholarChain.IdNotPreserved` (`source-normalize`, review R4-MAJOR-1): the number of valid
  identifiers left out, per counter `<SOURCE>:<field pattern>`, counted for every retained copy
  (like its diagnostics; an identical extra copy is counted again). Names come from a fixed list
  (`NotPreservedCounters.Known`); any other pattern (for example an `ids` key that is a case
  variant of a namespace key, `ids.ARXIV`) is counted under `<SOURCE>:OTHER`. So the group holds at
  most **34** counters whatever the input holds (29 before work order C5, which adds
  `OPENALEX:volume.id`, `OPENALEX:institutions[].*`, `CROSSREF:update-policy`,
  `CROSSREF:assertion[].*`, `CROSSREF:clinical-trial-number[].*`), and the longest name,
  `OPENALEX:authorships[].affiliations[].institution_ids[]`, has **55** characters (limit 64,
  `mapreduce.job.counters.counter.name.max`; review NIT-2). Crossref `relation` IDs of every type
  are one counter, `CROSSREF:relation.*[].id` (the diagnostic keeps the type); likewise one counter
  each for host organizations, funders, awards and Crossref affiliation IDs. The list:
  `OPENALEX:` `referenced_works[]`, `related_works[]`, `locations[].source.id`,
  `authorships[].institutions[].lineage[]`, `authorships[].affiliations[].institution_ids[]`,
  `authorships[].author.observed_orcids[]`, `corresponding_author_ids[]`,
  `corresponding_institution_ids[]`, `primary_location.doi`, `primary_location.id`,
  `locations[].doi`, `locations[].id`, `*.source.host_organization*`, `funders[].*`, `awards[].*`,
  `volume.id`, `institutions[].*`, `ids.dblp`, `ids.dblp-pid`, `ids.orcid`, `ids.arxiv`, `OTHER`;
  `CROSSREF:` `relation.*[].id`, `reference[].DOI`, `update-to[].DOI`, `funder[].DOI`,
  `editor[].ORCID`, `chair[].ORCID`, `translator[].ORCID`, `*[].affiliation[].id*`,
  `update-policy`, `assertion[].*`, `clinical-trial-number[].*`, `OTHER`.
- **Job 2 counter total (review R5-MAJOR-1).** Hadoop's default `mapreduce.job.counters.max` is
  120. Only counters in user-defined groups count against it: in `hadoop-client-api` 3.5.0,
  `AbstractCounterGroup` calls `Limits.incrCounters` and `FrameworkCounterGroup` and
  `FileSystemCounterGroup` do not (observed with `javap -c` on the jar in the local Coursier
  cache). The most `source-normalize` can create is 10 (`ScholarChain`) + 21 (one per reject
  reason) + 4 (`ScholarChain.Output`) + 2 (`ScholarChain.SourceRecords`) + 10 (one per job 2
  diagnostic code) + 29 (`ScholarChain.IdNotPreserved`) = **76** before work order C5. C5 adds one
  diagnostic code (`UNROUTED_IDENTIFIER_FIELD`), five `IdNotPreserved` names and the 22 names of
  `ScholarChain.UnroutedIdentifier`: 10 + 21 + 4 + 2 + 11 + 34 + 22 = **104** (limit 120). Work
  order HP1 adds two reject codes, four `ScholarChain.NonCanonicalId` names and the
  `ScholarChain.Output` counter `IDENTIFIER_OCCURRENCE_LINES` (missed by the earlier pin, review
  R16 S4-2): 10 + 23 + 5 + 2 + 11 + 34 + 22 + 4 = **111**. The bound is now computed from the
  named lists the code writes from (`SourceNormalizeJob.counterNames`, with
  `SourceNormalizeJob.OutputCounters`), and job 1's likewise (`DblpExtractJob.counterNames`: 10 +
  23 + 9 record types + 4 `ScholarChain.Links` + 5 outputs + 4 diagnostic codes + 2
  `NonCanonicalId` = **57**). Tests: `SourceR5Suite` "NIT-2 and the job 2 counter bound: …",
  `SourceC5Suite` "C5 item 1: the job 2 counter bound …", and `ExactIdentifierSuite` "R16 S4-2:
  jobs 1 and 2 write only counters of their named lists; bounds 57 and 111" (every user-defined
  counter the shared Phase 4 run wrote is in the list).
- `ScholarChain.UnroutedIdentifier` (`source-normalize`, work order C5): backstop hits per value,
  counted for every retained copy, under `<SOURCE>:<kind>` with kind one of `DOI`, `ORCID`,
  `ARXIV`, `OPENALEX`, `ROR`, `WIKIDATA`, `RESOLVER_URL`, `ISSN`, `ISBN`, `KEY` (key-only hit) and
  `EXCLUDED` (a hit under a documented exclusion): 11 per source, 22 in all, a fixed set.
- Curated outputs (`CuratedLayout.sourceNormalized`, `source=openalex|crossref`): `works`,
  `unsupported-identifiers`, `author-mentions`, `source-work-attributes`, `venues`,
  `institutions`, `topics`; each with `_SUCCESS` (an empty directory with `_SUCCESS` means no
  record, for example Crossref venues). Since work order HP2 also `work-topics` and
  `source-mention-attributes`, and `mention-teams` and `mention-pairs` build the teams,
  authorships and pairs of job 2's works too (section "Work-topic links, source mention attributes
  and teams for every source").
- Tests: `SourceNormalizerSuite` (unit, both normalizers, every valid and malformed fixture line,
  crafted records, excerpts) and `SourcePipelineSuite` (local runner on the four fixtures:
  counters, reject reasons and provenance, curated records and order, abstract references against
  the run manifest, determinism over two runs, gzip input); review R4 (C3): `SourceR4Suite`
  (unit: identifier fields, diagnostics, counter names, excerpts, reject codes, shapes) and
  `SourceJobPolicySuite` (`KeyPolicy`, mapper fail-fast, one crafted two-snapshot pipeline run for
  duplicate merge, `SNAPSHOT_CONFLICT`, rekey `RECORD_CONFLICT`, `IdNotPreserved` counters,
  excerpts, retention and line counts; one run over the REAL Phase 3 OpenAlex and Crossref samples);
  review R5 (C4): `SourceR5Suite` (unit: the R5-MAJOR-1 identifier fields on the REAL OpenAlex
  sample and on crafted OpenAlex and Crossref records, `rawNamespace` from the field name, no
  abstract text in `reason` or `rawValue`, the fixed `MALFORMED_JSON` reason, `cut` and `strip`,
  the JSON-array `rawValue`, counter names and the job 2 counter total) and `SourceJobPolicySuite`
  "R5-MINOR-4 job 2: …" (a 300-value `rawValue` cut at 1000 characters, full counter).

### Source fields not preserved, pending contract decisions

Read and left out of every curated record (no core record holds them). Identifier fields: an
invalid value is an `INVALID_FOR_NAMESPACE` unsupported identifier; a valid one is reported once
per record and field pattern and counted in `ScholarChain.IdNotPreserved` (codes and counters
above); a value the record already holds is not reported. Non-identifier fields are not reported.
Per-value preservation of valid IDs waits for the human's decision on CP gaps (a)/(h); no record
is invented for it.

| Identifier field (pattern) | Source | Diagnostic code | Counter (`<SOURCE>:…`) | Pending |
|---|---|---|---|---|
| `referenced_works[]` | OpenAlex | `RELATED_WORK_ID_NOT_PRESERVED` | `referenced_works[]` | CP gaps (a)/(h) |
| `related_works[]` | OpenAlex | `RELATED_WORK_ID_NOT_PRESERVED` | `related_works[]` | CP gaps (a)/(h) |
| `authorships[].institutions[].lineage[]` (ancestor institutions) | OpenAlex | `SUPPORTED_ID_NOT_PRESERVED` | same | not in any proposal yet |
| `authorships[].affiliations[].institution_ids[]` | OpenAlex | `SUPPORTED_ID_NOT_PRESERVED` | same | not in any proposal yet |
| `authorships[].author.observed_orcids[]` | OpenAlex | `SUPPORTED_ID_NOT_PRESERVED` | same | not in any proposal yet |
| `locations[].source.id` (non-primary sources) | OpenAlex | `SUPPORTED_ID_NOT_PRESERVED` | same | not in any proposal yet |
| `ids.<namespace key>` other than `openalex`, `doi` | OpenAlex | `SUPPORTED_ID_NOT_PRESERVED` | `ids.<key>`, else `OTHER` | not in any proposal yet |
| `relation.<type>[].id` (valid DOI, arXiv ID) | Crossref | `RELATED_WORK_ID_NOT_PRESERVED` | `relation.*[].id` | still in no work record; since HP1 each valid work ID is preserved as a `RELATED_WORK_ID` exact identifier occurrence (README job 3); the diagnostic and counter are kept unchanged (they describe the work record) |
| `reference[].DOI` (cited works) | Crossref | `RELATED_WORK_ID_NOT_PRESERVED` | `reference[].DOI` | CP gaps (a)/(h) |
| `update-to[].DOI` (updated works) | Crossref | `RELATED_WORK_ID_NOT_PRESERVED` | `update-to[].DOI` | CP gaps (a)/(h) |
| `funder[].DOI` (funder registry) | Crossref | `SUPPORTED_ID_NOT_PRESERVED` | `funder[].DOI` | not in any proposal yet |
| `corresponding_author_ids[]` (`A` IDs no mention holds) | OpenAlex | `SUPPORTED_ID_NOT_PRESERVED` | same | not in any proposal yet |
| `corresponding_institution_ids[]` (`I` IDs no mention holds) | OpenAlex | `SUPPORTED_ID_NOT_PRESERVED` | same | not in any proposal yet |
| `primary_location.doi`, `locations[].doi` (a DOI other than the work's) | OpenAlex | `SUPPORTED_ID_NOT_PRESERVED` | same | not in any proposal yet |
| `primary_location.id`, `locations[].id` (`doi:` other than the work's; other prefixes are unsupported identifiers) | OpenAlex | `SUPPORTED_ID_NOT_PRESERVED` | same | not in any proposal yet |
| `primary_location.source.host_organization`, `…host_organization_lineage[]`, the same on `locations[].source` (valid core OpenAlex IDs; publisher `P` IDs are unsupported identifiers) | OpenAlex | `SUPPORTED_ID_NOT_PRESERVED` | `*.source.host_organization*` | not in any proposal yet |
| ID members of `funders[]` (for example `doi`), valid in a core namespace | OpenAlex | `SUPPORTED_ID_NOT_PRESERVED` | `funders[].*` | not in any proposal yet |
| ID members of `awards[]` (for example `doi`), valid in a core namespace | OpenAlex | `SUPPORTED_ID_NOT_PRESERVED` | `awards[].*` | not in any proposal yet |
| `editor[].ORCID`, `chair[].ORCID`, `translator[].ORCID` (not an author mention's ORCID) | Crossref | `SUPPORTED_ID_NOT_PRESERVED` | same | not in any proposal yet |
| `<role>[].affiliation[].id[].id` with a core-namespace `id-type` (for example `DOI`) | Crossref | `SUPPORTED_ID_NOT_PRESERVED` | `*[].affiliation[].id*` | not in any proposal yet |
| `volume.id` (the parent work's `W` ID; C5) | OpenAlex | `RELATED_WORK_ID_NOT_PRESERVED` | `volume.id` | CP gaps (a)/(h) |
| `best_oa_location.doi`, `.id`, `.source.id` (C5) | OpenAlex | `SUPPORTED_ID_NOT_PRESERVED` | `locations[].doi`, `locations[].id`, `locations[].source.id` | not in any proposal yet |
| `institutions[].id`, `institutions[].lineage[]` (work-level, `I` IDs no mention holds; C5) | OpenAlex | `SUPPORTED_ID_NOT_PRESERVED` | `institutions[].*` | not in any proposal yet |
| `update-policy` (policy DOI, not a work identity; C5) | Crossref | `SUPPORTED_ID_NOT_PRESERVED` | `update-policy` | not in any proposal yet |
| `assertion[].value`, `.URL`, `.explanation.URL` (valid in a core namespace; C5) | Crossref | `SUPPORTED_ID_NOT_PRESERVED` | `assertion[].*` | not in any proposal yet |
| `clinical-trial-number[].registry` (registry DOI; C5) | Crossref | `SUPPORTED_ID_NOT_PRESERVED` | `clinical-trial-number[].*` | not in any proposal yet |

Identifier fields whose values have no core namespace are preserved per value as
`UNSUPPORTED_NAMESPACE` unsupported identifiers (see the field mappings above): `concepts[].id` and
`concepts[].wikidata`, publisher `P` IDs in `host_organization` and its lineage, the ISSNs of
every location source, funder and award IDs, ROR IDs, award numbers, location IDs with a
non-namespace prefix, Crossref affiliation IDs (for example ROR), and (C5) the work-level
`institutions[].ror`, Crossref `funder[].award[]`, `reference[].ISSN`, `reference[].ISBN` and
`clinical-trial-number[].clinical-trial-number`. Fields deliberately not routed are listed, each
with its reason, in the exclusion list of "Generic backstop" below; any other unread
identifier-shaped or identifier-keyed member is reported by the backstop.

### Generic backstop: no silent loss of identifier fields (work order C5)

Reviews R4, R5 and R6 each found more unread identifier fields, so job 2 also has a structural
guarantee (`UnroutedIdentifiers`, run after a record is normalized and before it is kept):

- **Walk.** Every member of the input JSON object, after abstract members are removed
  (`JsonExcerpt.strip`), object members in key order, array elements in index order; paths in
  `path-segment-v1`. Deterministic; linear in the record's size. **Depth bound (review
  R7-NIT-4):** both `strip` and the walk recurse, so nesting is bounded at
  `JsonExcerpt.MaxDepth` = 256 levels: `strip` replaces a deeper container by the fixed text
  `(nested deeper than 256 levels; not rendered)` (never input text, so excerpts and `J.raw`
  renderings stay bounded and abstract-free), and the walk does not descend into a container at
  level 256 (a top-level member is level 1) and reports it once as `UNEXPECTED_SHAPE` (`field` =
  its path, `rawValue` = that fixed text). Identifiers below that level are not scanned. The JSON
  parser itself is not recursive (test: a 100 000-level array parses, normalizes and is reported
  without a stack overflow).
- **Consumed** (skipped with its subtree): a field path the normalizer handed to its collector (used,
  preserved as an unsupported identifier, or reported as a diagnostic, including
  `UNEXPECTED_SHAPE` subtrees), or a **read rule** (`UnroutedIdentifiers.ReadRule`): a field the
  normalizer reads for record output without the collector, **only when it actually read it**
  (review R7-MINOR-1). A scalar rule consumes the field only when its value is a string or a
  number (the normalizer reads only text or numbers there), so an object or a list at that path
  (for example an object-valued `title` or `updated_date`) is walked like any other member. Rules:
  OpenAlex `id`, `doi`, `ids.doi`, `title`, `display_name` (only when `title` has no text),
  `publication_year`, `type`, `updated_date`, `abstract_inverted_index` (subtree),
  `authorships[].raw_author_name`, `authorships[].author.display_name` (a name: the fallback
  mention name, else the second name listed under CP gap (g); consumed whenever it is text, a
  documented choice), `authorships[].institutions[].display_name`,
  `authorships[].institutions[].country_code`, `primary_location.source.display_name`,
  `primary_location.source.type`, `primary_location.landing_page_url` and `.pdf_url` (only when
  `locations` is not a list), `locations[].landing_page_url`, `locations[].pdf_url`,
  `topics[].display_name`, `primary_topic.display_name`. Crossref: `DOI`, `URL`, `type`,
  `title[]`, `container-title[]` (text elements), `issued` (subtree, only when it supplies the
  year: an object with non-null `date-parts`), `published` (subtree, only when it supplies the
  year because `issued` does not), `deposited.date-time`, `abstract` (subtree), `author[].name`,
  `author[].given`, `author[].family`, `link[].URL`.
- **Conditional exclusions** (review R7-MINOR-1, MINOR-2): copies the normalizer did not read
  because it read the original; a hit there is counted under `<SOURCE>:EXCLUDED`. When the
  condition fails, the field is read (a read rule) or walked and reported.

| Pattern | Source | Condition | Reason |
|---|---|---|---|
| `display_name` | OpenAlex | `title` has text | a copy of the work title, which is read |
| `primary_location.landing_page_url`, `primary_location.pdf_url` | OpenAlex | `locations` is a non-empty list (review R8-NIT-2: with an empty list the links are neither read nor a copy, so the backstop reports them; test `SourceR7Suite` "R8-NIT-2: …") | a copy of a `locations[]` link, read there |
| `grants` | OpenAlex | `funders` or `awards` is a non-empty list | legacy alias of `funders[]`/`awards[]`, which are routed; without them, `grants` IDs are reported as `UNROUTED_IDENTIFIER_FIELD` hits (MINOR-2) |
| `published` | Crossref | `issued` supplies the year | a publication date; the year is read from `issued` |

  Tests: `SourceR7Suite` "R7-MINOR-1: …" (four tests) and "R7-MINOR-2: …".
- **Hit:** an unconsumed string or number leaf whose (a) string value is identifier-shaped — it
  normalizes under core's `doi`, `orcid` or `arxiv` rule; or it is an `http`/`https` URL on a
  resolver host (`openalex.org`, `orcid.org`, `doi.org`, `dx.doi.org`, `ror.org`, `wikidata.org`,
  `www.wikidata.org`, `arxiv.org`, `pubmed.ncbi.nlm.nih.gov`, `www.ncbi.nlm.nih.gov`,
  `id.crossref.org`, `isni.org`, `viaf.org`, `id.loc.gov`, `hdl.handle.net`, `identifiers.org`,
  `n2t.net`); or it has an ISSN shape (`NNNN-NNNC`) or an ISBN shape (ISBN-13 starting `978`/`979`,
  13 digits with optional hyphens or spaces; hyphenated ISBN-10) — or (b) whose key (for an array
  element, the array's key) is identifier-like after `strip` and ASCII lower-casing: exactly `id`,
  `ids`, `doi`, `issn`, `issn_l`, `eissn`, `isbn`, `orcid`, `ror`, `grid`, `isni`, `wikidata`,
  `pmid`, `pmcid`, `mag`, `arxiv`, `openalex`, `dblp`, `dblp-pid`, `member`, `prefix`, or ending in
  `_id`, `_ids`, `-id`, `-ids`. Not value shapes, by design: DBLP keys and PIDs (core's rule
  accepts any `/`-separated token, such as `application/pdf`) and a bare OpenAlex ID (`S12` looks
  like a page or issue number); the URL form of an OpenAlex ID is a shape. Booleans and nulls are
  never hits.
- **Report:** one `UNROUTED_IDENTIFIER_FIELD` field diagnostic per record and field pattern
  (`field` = the pattern, `rawValue` = the values as a JSON array of strings, numbers as their JSON
  text, at most 64 values, cut at 1000 characters like the not-preserved diagnostic; `message`
  starts with the number of values and names their kinds). At most **16** patterns per record get
  their own diagnostic; the values of further patterns share one diagnostic with `field` `*`. Every
  hit is counted in `ScholarChain.UnroutedIdentifier` (`<SOURCE>:<kind>`, above). A hit is neither
  preserved nor counted as preserved.
- **Exclusions** (a pattern covers its subtree; a hit there is counted under `<SOURCE>:EXCLUDED`,
  not reported, and not counted as preserved):

| Pattern | Source | Reason |
|---|---|---|
| `keywords[].id` | OpenAlex | OpenAlex keyword URL: a vocabulary term, not an identity of a work, person, institution or venue |
| `sustainable_development_goals[].id` | OpenAlex | UN SDG URL: a classification term, not an identity |
| `mesh[].descriptor_ui`, `mesh[].qualifier_ui` | OpenAlex | MeSH codes: subject terms, not identities |
| `grants` | OpenAlex | conditional since R7-MINOR-2: only when `funders` or `awards` is a non-empty list (table above) |
| `open_access.oa_url` | OpenAlex | a copy of a location's landing or PDF URL (a link, read under `locations[]`) |
| `best_oa_location.landing_page_url`, `best_oa_location.pdf_url` | OpenAlex | a copy of a `locations[]` link, read there |
| `biblio` | OpenAlex | volume, issue and page numbers; a page range can look like an ISSN |
| `prefix` | Crossref | the DOI registrant prefix, derivable from `DOI` |
| `member` | Crossref | Crossref member (depositor account) number, not an identity of the work or a contributor |
| `issn-type` | Crossref | typed copy of `ISSN[]`, which is routed |
| `isbn-type` | Crossref | typed copy of `ISBN[]`, which is routed |
| `page` | Crossref | page range; can look like an ISSN |

- **Expected hit set on the repository samples (tested exactly):** the REAL OpenAlex sample (5
  works) and the REAL Crossref sample (5 works): **no hit**. Excluded hits: OpenAlex
  `keywords[].id` (21 values) and, since R7-MINOR-1, `primary_location.landing_page_url` (5 DOI
  URLs, copies of `locations[]` links; before R7 they were consumed unconditionally), so
  `OPENALEX:EXCLUDED` is 26; Crossref `member` (5), `prefix` (5), `isbn-type[].value` (10). The
  Phase 4 fixtures (valid and malformed, OpenAlex and Crossref): no hit, no excluded hit. Tests:
  `SourceC5Suite` "C5 item 1: …" (the sample sets, an injected identifier at depth 3, key-only
  hits, shapes and keys, exclusions, the per-record bound, the counter bound).
- **Residual:** an identifier in a consumed text field (for example a DOI inside a title) and an
  identifier whose value has no listed shape under a key that is not identifier-like are not seen.
  **Identifiers under a nested abstract key are never scanned** (review R7-NIT-5): every
  `abstract` or `abstract_inverted_index` member is removed at any depth before the walk (so no
  abstract text can reach a diagnostic), which also hides any identifier inside such a member, for
  example `extra.Abstract.doi` (test `SourceR7Suite` "R7-NIT-5: …"). Identifiers nested deeper
  than 256 levels are not scanned (reported as `UNEXPECTED_SHAPE`, above).
- **ISSN shape and year ranges (review R7-NIT-2):** a value of the ISSN shape whose halves are both
  years in 1500..2099, the second not before the first (`2019-2020`), is a year range, not an
  identifier shape (no backstop hit; a Crossref `assertion[]` value of that form is not an
  identifier). Residual: a real ISSN of that form (for example `1999-2005`) is not recognised by
  shape either. Test: `SourceR7Suite` "R7-NIT-2: …".
- **`message` bound (review R7-NIT-6):** a diagnostic `message` can name input-derived field
  patterns (the `*` diagnostic lists up to 8); every `field-diagnostic-v1` `message` is cut at
  1000 characters plus `...` (`FieldDiagnostic.boundedMessage`), in both jobs that write
  diagnostics. `field` holds a field pattern for the backstop code, or `*`. Test: `SourceR7Suite`
  "R7-NIT-6: …".

| Field | Source | Pending |
|---|---|---|
| work-topic links: which topics a work has, with scores (`topics[]`, `primary_topic`), Crossref `subject[]` | OpenAlex, Crossref | done in HP2: `work-topics` ("Work-topic links, source mention attributes and teams for every source" below) |
| `author_position`, Crossref `sequence`, given/family split, `authenticated-orcid`, the second OpenAlex name (`author.display_name` when `raw_author_name` is used), `raw_affiliation_strings`, Crossref `affiliation[].name` | OpenAlex, Crossref | done in HP2: `source-mention-attributes` (same section) |
| ORCID record summaries | ORCID | done in HP1: `orcid-normalize` ("ORCID normalizer" below) |
| concept names and scores (their IDs are identifiers, above), `keywords` (names and scores; their IDs are excluded in "Generic backstop"), `grants` (excluded there when `funders` or `awards` is a non-empty list, otherwise reported as `UNROUTED_IDENTIFIER_FIELD`; PD1, R7-MINOR-2), the link of `affiliations[].institution_ids` to its raw affiliation string, the corresponding-author flag, extra `title[1..]`, `subtitle`, `container-title[1..]`, `issn-type`, funder and award names | OpenAlex, Crossref | not in any proposal yet; listed for the human |

## Work-topic links, source mention attributes and teams for every source (work order HP2)

Work order HP2 implements D1 items 3, 4 and 7 (approved 2026-11-12) with the core types
`SourceWorkTopic` (CONTRACTS.md §5.10), `SourceMentionAttributes` (§5.11), `MentionTeam`,
`MentionAuthorship` and `MentionPairCandidate` (§5.3), their validators (§7.1), `RecordKeys` and the
`CuratedLayout` record types `work-topics` and `source-mention-attributes` (§6.2). No core, contract
or stable-ID change; no new ID formula (`sw1:`, `am1:`, `tp1:`, `mp1:` are the approved IDs).
Code: `source/SourceLinks.scala` (the two mappings), the normalizers, `jobs/SourceNormalizeJob.scala`,
`jobs/SourceRekeyJob.scala`, `jobs/MentionTeamsJob.scala`, `jobs/MentionPairsJob.scala`,
`pipeline/HadoopPipeline.scala`.

### Normalizer fields feeding each record

- **`work-topics` (`SourceWorkTopic`), README Phase 4 job 7 topic files.**
  - OpenAlex: each `topics[i]` object and `primary_topic` with a `display_name` text becomes one
    link: `fieldPath` `topics[i]` or `primary_topic`; `label` = `display_name` (verbatim);
    `topicId` = `tp1:openalex:T…` of a valid `T` ID in `id`, else null (an invalid `id` is still
    preserved as an `INVALID_FOR_NAMESPACE` unsupported identifier, as before); `sourceScore` =
    `score` when it is a finite JSON number, null when absent or null, and any other value is an
    `UNEXPECTED_SHAPE` diagnostic (`topics[i].score`) with a null score. A topic without
    `display_name` gets no link (it already has an `ENTITY_WITHOUT_NAME` diagnostic). **A
    `primary_topic` that repeats a `topics[]` entry is still its own record**: its field path
    differs, so the file key `<sourceWorkId> <fieldPath>` stays unique and no key rule is broken
    (the Phase 4 fixture's `W99990000000001` has both, tested).
  - Crossref: each text element `subject[i]` becomes one link, `topicId` null (no core rule derives
    a topic ID from a subject label), `label` verbatim, `sourceScore` null. A blank element is left
    out with `INVALID_ATTRIBUTE`; a non-text element, or a `subject` that is not a list, is
    `UNEXPECTED_SHAPE`; a null element is skipped.
  - `source`, `sourceRecordId`, `workId` and the provenance are the work record's own; each link
    is checked by core's validator, and one core refuses is left out with `INVALID_ATTRIBUTE`.
- **`source-mention-attributes` (`SourceMentionAttributes`), README Phase 4 job 2.** One record
  per author mention of every retained OpenAlex and Crossref work, `mentionId` = the mention's
  existing `am1:` (so the count equals the curated `author-mentions` count, tested):
  - OpenAlex `authorships[i]`: `sourceDisplayName` = `author.display_name` when `raw_author_name`
    gave the mention's `rawName` (the second name; kept verbatim even when the two are equal), else
    null (then `author.display_name` is the `rawName` itself); `positionLabel` =
    `author_position`; `affiliationTexts` = the text elements of `raw_affiliation_strings[]` in
    order, duplicates kept; `givenName`, `familyName`, `orcidAuthenticated` null (OpenAlex has no
    name split and no authentication flag).
  - Crossref `author[i]`: `givenName` = `given`, `familyName` = `family` (verbatim, also for an
    author whose `rawName` came from `name`); `positionLabel` = `sequence`; `affiliationTexts` =
    the text `name` of each `affiliation[j]` object, in order, **also when that affiliation has an
    `id`** (the chosen reading, review U1-NIT-1: the name is the affiliation's text whatever
    identifiers it carries; its `id` entries are read separately as identifiers, "Field mapping,
    Crossref"); `orcidAuthenticated` = a JSON boolean `authenticated-orcid`; `sourceDisplayName`
    null.
  - Blank or absent text is null (or left out of `affiliationTexts`), as `J.text` reads text
    everywhere in job 2; a non-text value where text is expected (a number as `author_position`,
    a non-boolean `authenticated-orcid`, a non-list `raw_affiliation_strings`, and since HP3 item 0
    a non-text OpenAlex `author.display_name` read as the second name, review U1-NIT-2) is an
    `UNEXPECTED_SHAPE` diagnostic and left out. Each optional value is kept only when core accepts
    the record with it (else `INVALID_ATTRIBUTE`, as for `SourceWorkAttributes`).
- Both are added to `NormalizedWork` and validated with the work (`SourceSupport.validated`), so a
  record core refuses can never be written.

### Keys, layout, jobs, counters

- `source-normalize` writes both as re-keyed working records (`rekey/work-topics/…`,
  `rekey/source-mention-attributes/…`; `SourceNormalizeJob.RekeyTypes`), and `source-rekey`
  validates and sorts them by their file keys (`RecordKeys.sourceWorkTopic`:
  `<sourceWorkId> <fieldPath>`; `RecordKeys.sourceMentionAttributes`: `mentionId`; shuffle key
  `<record type>\t<SOURCE>\t<snapshot>\t<record key>`, so each part file is sorted byte-wise by
  the record key, §6.1). Identical copies merge (`DUPLICATE_RECORDS`), differing copies are
  `RECORD_CONFLICT`, as for the other re-keyed types.
- Layout (source-normalized, §6.2): `curated/work-topics/source=openalex|crossref/snapshot=S/run=R/`
  and `curated/source-mention-attributes/source=openalex|crossref/snapshot=S/run=R/`, each with
  `_SUCCESS`; listed in the run report's `outputs` (`work-topics/<source>/<snapshot>`,
  `source-mention-attributes/<source>/<snapshot>`).
- Counters: `source-rekey` `ScholarChain.Output` / `WORK_TOPICS`, `SOURCE_MENTION_ATTRIBUTES`.
  `source-normalize`'s counter list is unchanged (it counts no re-keyed record), so its bound stays
  **111**.
- **Backstop and `IdNotPreserved` (item 3).** The fields now preserved are read rules of the
  generic backstop (`UnroutedIdentifiers.Consumed`): OpenAlex `topics[].score`,
  `primary_topic.score`, `authorships[].author_position`,
  `authorships[].raw_affiliation_strings[]`; Crossref `subject[]`, `author[].sequence`,
  `author[].affiliation[].name` (`authorships[].author.display_name`, `topics[].display_name`,
  `primary_topic.display_name`, `author[].given` and `author[].family` were read rules already;
  `authenticated-orcid` is a boolean, never a hit). None of these fields is an identifier, so none
  had an `IdNotPreserved` counter and none is removed; their values are not identifier-shaped on the
  committed samples, so the pinned backstop hit and `EXCLUDED` counts do not change.
- **Whole-value identifiers in labels (HP3 item 0, review U1-MINOR-2, orchestrator decision).**
  Three of these read rules hold labels or affiliation texts (`UnroutedIdentifiers.LabelReads`):
  OpenAlex `authorships[].raw_affiliation_strings[]`, Crossref `subject[]` and
  `author[].affiliation[].name`. A value of one of them that is, **as a whole**, identifier-shaped
  (any `valueKind` the backstop recognises: DOI, ORCID, arXiv, OpenAlex, ROR, Wikidata, resolver
  URL, ISSN, ISBN) is kept as text (in `affiliationTexts`, or as the `SourceWorkTopic` label) and is
  **also** reported and counted by the backstop as before HP2: an `UNROUTED_IDENTIFIER_FIELD`
  diagnostic at the rule's pattern whose message says "but this mapping reads this field only as
  text (label or affiliation text): kept as text only, not as an identifier" (wording corrected in
  work order HX5, R21 M5-NIT-2: before, it also said that no rule reads the field), and the
  `UnroutedIdentifier` counter of its kind. So no whole-value identifier disappears silently.
  **Overflow:** a record lists at most `MaxPatterns` field patterns; hits in further patterns,
  label patterns included, are folded into the one overflow diagnostic, whose message says "not
  preserved" for all of them, although the text of a label hit is still kept (in
  `affiliationTexts` or the topic label). The counters count every hit either way. An identifier written **inside** a longer affiliation string or
  subject label is not reported (the residual already stated for titles). Sibling identifier fields
  are unaffected: a Crossref `affiliation[j].id` is read by the normalizer and reported as before.
  Test: `HP3CarryOverSuite` "HP3 item 0 (U1-MINOR-1/2): an identifier-shaped label is kept as text
  and still reported" (a ROR URL in `raw_affiliation_strings[k]`, a DOI URL in
  `affiliation[j].name` with a ROR `affiliation[j].id`, a DOI URL in `subject[]`); removing a read
  rule changes the message (and the sibling or label assertions fail), widening one to a subtree
  hides the label hit.

### Teams, authorships and pairs for OpenAlex and Crossref (README job 6, D1 item 7)

- **Run order.** README job 2 (`source-normalize`, `source-rekey`) now runs **before**
  `mention-teams` and `mention-pairs` (table "Job numbering"), because the team jobs read its
  curated works.
- `mention-teams` reads every curated `works` file of the run: DBLP (job 1) and OpenAlex and
  Crossref (`source-normalize`). A work of any source gives one `MentionTeam` through the same `T`
  shuffle keyed by `sw1:`, the same multi-snapshot merge and validation, and the same oversize-team
  policy (P4-9: counted, reported in `oversize-teams`, all pairs emitted). Positions are the
  order of OpenAlex `authorships[]` and Crossref `author[]` (the mentions' `am1:` IDs, `mentionIds`
  in position order); `year` is the work's year. Only a DBLP work also emits its `M` author
  mentions (and job 1's attributes their `S` lines): OpenAlex and Crossref author mentions are
  curated by `source-rekey` and are not written again.
- `mention-pairs` reads every team: one `MentionAuthorship` per position and n(n-1)/2
  `MentionPairCandidate`s per team, whatever the source, consolidated by `pairId` as before. The
  same paper read from DBLP and from OpenAlex gives two teams and two sets of pairs (correct at
  the candidate level, "before duplicates are consolidated"; Phase 6 counts a collaboration once
  after entity resolution, core `PairConsolidation`).
- **Counters per source** (group `ScholarChain.TeamsBySource`, names `<SOURCE>:<name>`; only DBLP,
  OpenAlex and Crossref works reach the team jobs, so at most 3 sources x 5 names = 15, the bound
  `Common.scala` states too, HP3 item 0, U3-NIT-1): `mention-teams` `MENTION_TEAMS`, `OVERSIZE_AUTHOR_TEAM`; `mention-pairs`
  `MENTION_AUTHORSHIPS`, `PAIRS_EXPANDED_BEFORE_CONSOLIDATION`, `MENTION_PAIR_CANDIDATES`. The
  existing totals (`ScholarChain.Output`, `OVERSIZE_AUTHOR_TEAM`, `EMITTED_PAIRS`) now cover every
  source and equal the sums per source (tested).
- **Reports.** `oversize-teams` (`oversize-team-v1`, which already carries `source`) lists the
  oversize teams of every source. `team-stats` (`team-stats-v1`) is now the largest team over all
  sources, and its `teams` total counts every source. New: `team-stats-by-source`
  (`source-team-stats-v1`: `source`, `maxTeamSize`, `sourceWorkId`, `workId`, `sourceRecordId`,
  `pairCount`, `teams`), one line per source per reducer, which the driver reduces to one per
  source (largest team, ties by `sourceWorkId`; teams summed): `PipelineResult.largestTeamBySource`,
  `counters.json` `largestTeamBySource`, and the `LocalSampleRun` summary (`largest team <SOURCE>
  …`).
- **Bounded oversize-team list (HP3 item 0, review U2-MINOR-4).** As for oversize blocks
  (R8-MINOR-3), the driver streams the `oversize-teams` report and keeps only the 10 largest
  (`MentionTeamsJob.ListedOversizeTeams`; team size descending, then source and `sourceWorkId` in
  byte order; at most 40 held while streaming, trimmed to 10 on reaching 40 since work order HX5,
  R21 M3-NIT-2): `PipelineResult.oversizeTeams` and `counters.json`
  `oversizeTeams` carry those, `oversizeTeamCount` the total and `oversizeTeamsReport` the report
  directory (additive fields of `hadoop-run-report-v1`); the summary prints `oversize teams <n>
  (the <k> largest listed; all in <dir>)` and one `oversize team <SOURCE> <sourceRecordId> size …`
  line per listed team. Every oversize team stays in `reports/oversize-teams/`. Tests:
  `HP3CarryOverSuite` "HP3 item 0 (U2-MINOR-4): …" (57 reports, count and top 10, the summary
  lines) and "HP3 item 0 (U2-MINOR-4, U2-NIT-3): counters.json and the summary: teams per source"
  (the shared run's `counters.json`, `largestTeamBySource` and every `largest team <SOURCE>` line).
- **DBLP output unchanged byte for byte.** DBLP teams, authorships and pairs keep their bytes, and
  the DBLP `author-mentions` and `source-work-attributes` files keep their bytes, file by file:
  tested by rerunning the two team jobs on the shared run's DBLP inputs only and comparing
  (`HP2Suite` "HP2 item 4: DBLP team output is byte-identical …"; to keep the test runtime, the
  pair rerun leaves out the oversize teams, whose 499 500 giant-team pairs are compared by the
  `LocalSampleRun` check instead), and observed by comparing the
  `LocalSampleRun` output before and after HP2 (the DBLP lines of every team file and the DBLP
  curated directories). **Pinned since HP3 item 0 (review U2-MINOR-1):** `HP3CarryOverSuite` "HP3
  item 0 (U2-MINOR-1): DBLP team, authorship and pair lines match the pinned digests" checks the
  line count and SHA-256 of the DBLP lines of `mention-teams` (81), `mention-authorships` (1 211)
  and `mention-pair-candidates` (500 851, the giant team's 499 500 pairs included) of the shared
  Phase 4 run. How the golden was derived: a pre-HP2 tree cannot be rebuilt from the repository
  (HP1 and HP2 are both uncommitted on top of commit `b58a0e9`, which predates HP1), so the
  digests were taken from the current code's shared run; HP2's before/after sample-run comparison
  (66 of 66 checks) is the evidence that this output equals the pre-HP2 output, and the digest
  now fails on any later change.
- **Job 5 effect.** `candidate-member-join` already reads every curated `mention-authorships`
  file, so OpenAlex and Crossref mentions now get their year (part tag `A`), and `yearDistance` is
  no longer omitted for them when both sides have a year (fewer `ScholarChain.FeatureOmitted`
  `MENTION_MENTION.yearDistance`).
- Tests: `HP2Suite` (golden records from the Phase 4 fixtures, every REAL sample record valid,
  crafted shapes, curated files valid, unique and sorted with counters, teams per source with
  n(n-1)/2 and years, oversize OpenAlex and Crossref teams, DBLP byte identity), plus the updated
  expectations of the suites that read the shared run. HP3 item 0 adds external-only runs
  (review U2-MINOR-2, U2-MINOR-3): `SourceJobPolicySuite` "HP3 item 0 (U2-MINOR-2/3): external-only
  run: team jobs run; W105 is one team, 2 snapshots" (both team jobs not skipped, one team per kept
  work, W105 kept identically in two snapshots is one team whose provenance lists both upstream
  snapshots, 0 rejects in both team jobs, the Crossref team's SCHOLARCHAIN provenance; every
  OpenAlex work there has one author and the Crossref work none, so no pair) and `SourcePipelineSuite` "HP3 item 0 (U2-MINOR-2/3):
  external-only run gives teams, authorships, pairs; provenance" (the Phase 4 OpenAlex and
  Crossref fixtures: teams of both sources, n(n-1)/2 pairs, 0 rejects, SCHOLARCHAIN provenance with
  `sourceRecordIds` = the `sw1:` and the upstream (`OPENALEX`|`CROSSREF`, snapshot) on every team,
  authorship and pair).

## Non-canonical identifiers (work order HP1; D1 item 5)

A value is **non-canonical** when core §2 accepts it but it differs from its normal form beyond the
carrier its source format defines. Hadoop applies the canonical-form rule of the dataset validator
(`datasets/scripts/parsers.py`, `is_canonical_in_carrier`; the "Identifier read rules" sections of
`datasets/schemas/dblp.md`, `crossref.md`, `openalex.md`, `orcid.md`), implemented once in
`common/Identifiers.scala` (`NonCanonicalIds`, policy label `noncanonical-carrier-v1`):

| Source field | Namespace | Canonical when |
|---|---|---|
| DBLP `ee` (a DOI link) | `doi` | the text needed no `String.strip` and is exactly one of `https://doi.org/`, `http://doi.org/`, `https://dx.doi.org/`, `http://dx.doi.org/` followed by the normal form |
| DBLP `author/@orcid` | `orcid` | equal to the normal form as written |
| OpenAlex `doi` | `doi` | one lower-case DOI URL carrier (as above) followed by the normal form |
| OpenAlex `authorships[].author.orcid`, Crossref `author[].ORCID` | `orcid` | exactly `https://orcid.org/` or `http://orcid.org/` followed by the normal form |
| Crossref `DOI` | `doi` | equal to the normal form as written |
| ORCID `common:orcid-identifier/common:path`, each claimed-work `external-id-value` in a core namespace | `orcid`, the value's namespace | equal to the normal form as written (text that `String.strip` changed is non-canonical) |

- Non-canonical values are **accepted, normalized and counted**, never rejected (CONTRACTS.md §2
  stays normative). Counter group `ScholarChain.NonCanonicalId`, one counter per
  `<SOURCE>:<namespace>` (for example `DBLP:doi`, `ORCID:orcid`), counted once per value by the
  mapper for every record the normalizer accepted (before the duplicate policy, so an identical
  extra copy counts again). Job 2 can write four such counters (OpenAlex and Crossref, `doi` and
  `orcid`): with `IDENTIFIER_OCCURRENCE_LINES` the job 2 counter bound is **111** (limit 120;
  "Job 2 counter total" above; review R16 S4-2). `orcid-normalize` writes `ORCID:orcid` and
  `ORCID:<namespace>` for every core namespace of a claimed-work external ID (bounded by the core
  namespace keys).
- **DBLP `ee` carriers (review R16 S4-1).** A DBLP `ee` is a DOI (or arXiv) link when it starts
  with one of the carrier prefixes compared as Java `String.regionMatches(true, …)` does, like
  core's prefix stripping and the dataset validator (`dblp.md`): `httpſ://doi.org/…` (U+017F) is
  a DOI link, and non-canonical. Test: `DblpRecordParserSuite` "R16 S4-1: …".
- **DBLP occurrence failures fail closed (review R16 S2-MINOR-2).** If a publication's occurrences
  cannot be built or validated (for example the `ee` text as read is missing), the publication is
  rejected with `SCHEMA_FAILURE`; with the parser's own output this is unreachable. Test:
  `DblpRecordParserSuite` "R16 S2-MINOR-2: …"; parser-level occurrence and non-canonical branches
  (non-first `ee`, the strip branch, an invalid DOI `ee`, upper-case carriers, canonical
  `http://dx.doi.org/` controls, a URL `@orcid`): "R16 S2-MINOR-3, S4-3: …"; job 2 branches
  (OpenAlex `doi` bare, `doi:`, upper-case carrier, whitespace; Crossref `DOI` with `doi:`;
  canonical `http://dx.doi.org/` and `http://orcid.org/` controls): `SourceOccurrenceSuite` "R16
  S4-3: …".
- **A numeric JSON ORCID (review R16 S4-7).** Job 2 reads an author ORCID with `J.raw`, so a JSON
  number that normalizes (a 16-digit compact iD) is kept; job 3's occurrence builder now reads it
  the same way, so it is located at `author.orcid` / `ORCID` and counted as non-canonical. Test:
  `SourceOccurrenceSuite` "R16 S4-7: …".
- The normalizers also return the (namespace, field path) of each value (`noncanonical`), so a test
  can compare per record.
- **ORCID external-ID rule: Hadoop's rule is the reference (human decision HP1-3).** The ORCID
  claimed-work values Hadoop checks (for `MALFORMED_DOI` and for non-canonical values) are exactly
  the `common:external-id` elements directly under each group's own `common:external-ids`
  (`activities:activities-summary/activities:works/activities:group/common:external-ids/common:external-id`);
  `common:external-id` elements at any other depth (for example inside a `work:work-summary`) are not
  read. The type is `common:external-id-type` with surrounding whitespace stripped, matched against
  the core namespace keys **case-insensitively** (`DOI` is `doi`; tested in `HP1bSuite` "HP1b item
  7: …"). Work order DS4 aligned the dataset validator to this rule (group-level reading,
  case-insensitive type) and added the external-id-rule fixture where the two used to disagree;
  Hadoop reads that fixture as the validator does (both records valid, `DOI`/`Doi` read as `doi`,
  the summary-level DOI not read: `OrcidJobSuite` "R16 S1-4, S6-NIT-6: …"). Work order DS5 then
  aligned the two remaining group-level differences (review R16 S6-MINOR-1, S6-MINOR-2): the
  validator now flags non-canonical values for every core namespace of a group-level external ID,
  as Hadoop does, and skips a missing, empty or whitespace-only value, as Hadoop does. **The
  validator agrees with Hadoop's ORCID external-ID rule**; Hadoop's rule stays the reference
  (human decision). Hadoop's side of both is pinned by crafted tests (review R17-T4-2):
  `OrcidNormalizerSuite` "R17-T4-2: …" (a blank, whitespace-only or missing value is skipped; a
  non-canonical `arXiv:…`, OpenAlex URL or lower-case `x` ORCID is flagged in its own namespace)
  and `OrcidJobSuite` "HP2 item 0: …" (a blank group-level value through `orcid-normalize`).
- **Cross-check with the dataset validator on the committed samples (tested; this shows agreement
  on those samples only, not equal rules):** over every committed sample of the four sources,
  Hadoop flags exactly the records the validator flags: DBLP `conf/synthp4/DupDoiB24`
  (`doi`), Crossref `10.5555/scholarchain-synthetic-p4-0022` (`doi`), OpenAlex `W99990000000004`
  (`doi`), ORCID `0000-0000-0001-119X` (`orcid`) and `0000-0000-0001-1202` (`doi`)
  (`OrcidNormalizerSuite` "non-canonical: Hadoop flags exactly the values the dataset validator
  flags on every sample"; the expected set was observed by running the parsers over
  `datasets/samples` on 2026-11-13). Pipeline counters: `ExactIdentifierSuite` "orcid-normalize: …".
- **Stated differences** (DS3; not exercised by the committed samples): the validator strips
  nothing from XML attributes and JSON strings, so a value there with surrounding whitespace is
  malformed for the validator and non-canonical for Hadoop (core §2 strips it); the validator applies
  no NFC; the validator requires the OpenAlex `doi` to be a DOI URL (a bare DOI there is malformed
  for the validator, non-canonical for Hadoop; so is a `doi:`-prefixed DOI there, review R16
  S4-4); Hadoop does not check OpenAlex `ids.doi` or `raw_orcid` (the validator reads neither).
  These are the only differences; the ORCID group-level rule is aligned (above, DS5).

## ORCID normalizer (README Phase 4 job 2 for ORCID; work order HP1)

Code: `orcid/OrcidNormalizer.scala` (`OrcidXmlInputFormat`, `OrcidNormalizer`, mapping
`orcid-summary-v1`), `jobs/OrcidNormalizeJob.scala`. Contracts: CONTRACTS.md §5.9 (`PersonRecord`,
ORCID only, F1 deferred), §5.6, §5.8, §6.1, §6.2. No core, contract or stable-ID change.

- **Input.** ORCID record summary XML (`<iD>-summary.xml`, one `record:record` per file in the
  public data file; the repository fixtures put several in one file inside a
  `scholarchain-fixture` wrapper). `OrcidXmlInputFormat` reuses the DBLP record-synchronizing
  scanner (`DblpRecordScanner`, now parameterized by its record element names and root element) with
  the single record element `record:record` and no root: a record starts at every `<record:record`
  followed by whitespace, `>` or `/`, independent of the bytes before it, so every split reader sees
  the same record starts and every record is read once (tested for every split size from 1 byte by
  97 on the non-canonical fixture, `OrcidNormalizerSuite` "ORCID reader: …"; for every split size
  of the malformed fixture and the four summaries and every 7th size of the two larger fixtures,
  and for the scanner parameters themselves (a 14-byte name, a custom root, an unclosed last record
  with no root, every split size of a crafted document), `DblpRecordScannerSuite` "R16
  S2-MINOR-1: …"; review R16 S2-MINOR-1). The scanner refuses an empty name list, names over 14
  bytes, an empty or non-ASCII name (US-ASCII encoding would turn a non-ASCII character into `?`;
  review R17 T3-NIT-3), name bytes that are not the name's US-ASCII bytes, and a root name outside
  1 to 13 bytes (the 16-byte look-ahead; R16 S2-NIT-2, S2-NIT-3), and a record byte limit
  (`maxRecordBytes`) below 64 (work order HX5, R21 M5-NIT-3). Compressed files are
  not split. Record byte limit: `scholarchain.hadoop.dblp.max-record-bytes` (shared with job 1).
  Encoding from the XML declaration (UTF-8, ISO-8859-1, US-ASCII).
- **Graph position.** Run order 6, after `mention-pairs` (since work order HP2, table "Job
  numbering"); skipped without ORCID input. Its occurrence
  lines are an input of job 3.
- **Key-value contract.**

| Job | Map input | Map output key → value | Reduce output |
|---|---|---|---|
| `orcid-normalize` | `OrcidXmlInputFormat`: (record start byte offset, raw record) | `W\tORCID\t<iD>` → envelope (person line, unsupported-identifier lines, occurrence lines; or a reject of a record whose iD is valid and trusted: `MALFORMED_DOI`, `NAME_NOT_PUBLIC`, `SCHEMA_FAILURE`, `OrcidNormalizeJob.IdKeyedRejects`); `R\t<input URI>\t<20-digit offset>` → reject envelope (no valid iD, or `RECORD_PATH_MISMATCH`: its `common:path` iD is not trusted, so it never meets, and never knocks out, the valid record of that iD; review R16 S1-3b) | `person-records/source=orcid/snapshot=<S>/part-*`, `unsupported-identifiers/source=orcid/snapshot=<S>/part-*`, `occurrences/source=orcid/snapshot=<S>/part-*` (working, job 3's input), `rejects/part-*` |

- **Partition and order.** `StableKeyPartitioner` (FNV-1a of the whole shuffle key), reduce tasks
  `reduceTasksFor("orcid-normalize")`. Inside one output directory the shuffle key orders the iD, so
  person records are sorted by `sourceRecordId` and unsupported identifiers by `<iD> <fieldPath>`
  (one record's are sorted by field path; an iD has no character at or below the space).
- **Duplicates.** `source-duplicate-key-v1` (`KeyPolicy`): per snapshot, identical valid records
  merge (`DUPLICATE_RECORDS`), otherwise every copy is rejected (valid ones `DUPLICATE_KEY_CONFLICT`).
  Person records carry no team signature, so the snapshot-conflict rule never fires; each snapshot
  writes its own directory.
- **Checks and reject codes** (the first failing check decides): `UNCLOSED_RECORD`,
  `OVERSIZE_RECORD`; `XML_PARSE_ERROR` (StAX, one configured factory per thread rather than per
  record, review R16 S1-6; DTD and external entities off, not namespace-aware:
  elements are matched by the qualified names the ORCID 3.0 dump writes, for example
  `common:path`); `MISSING_KEY` (no or empty `common:orcid-identifier/common:path`);
  `MALFORMED_KEY` (the iD fails core §2 `orcid`, check character included); `RECORD_PATH_MISMATCH`
  (new; `record:record/@path` names another iD after normalization); `MALFORMED_DOI` (a claimed-work
  `external-id-value` of type `doi` fails core's DOI rule after one prefix is stripped: the dataset
  validator's rule); `NAME_NOT_PUBLIC` (new; no public given or family name, so no `rawName`, which
  §5.9 requires; the record and its identifiers are not written); `SCHEMA_FAILURE` (core
  validation). Locator `byte-offset=<n>` (decompressed bytes, like job 1). **Fail closed (review
  R17 T2-NIT-1):** the reachable `SCHEMA_FAILURE` is a public name that `name-norm-v1` refuses
  (tested through the job, `OrcidJobSuite`); the three core-validation steps after it (the person
  record, its unsupported identifiers, its occurrences) are unreachable with the normalizer's own
  output and are kept so that a future mapping change can never write a record core refuses (the
  record is rejected and counted instead). An iD-keyed reject (`MALFORMED_DOI`, `NAME_NOT_PUBLIC`,
  `SCHEMA_FAILURE`) meets the valid record of its iD and both are rejected (`CONFLICT_RECORDS` 1),
  and `OVERSIZE_RECORD` and `UNCLOSED_RECORD` keep their codes and the raw iD through the job
  (review R17 T2-MINOR-1, T2-NIT-2; `OrcidJobSuite` "HP2 item 0: …").
- **Reject excerpts are masked (human decision HP1-2; `OrcidNormalizer.maskedExcerpt`).** The
  excerpt of an ORCID reject never holds the content of `personal-details` (given names, family
  name, credit name, other names) or any other free text beyond element names and identifiers. The
  record is scanned tag by tag (no XML parse, so malformed and truncated records are covered) and
  then cut to 240 characters. Kept: element names qualified with an ORCID 3.0 prefix
  (`OrcidNormalizer.ExcerptPrefixes`: `record`, `common`, `person`, `personal-details`, `work`,
  `activities`, `employment`, …; any other name, such as a fixture wrapper or tag-like text, with or
  without a colon, becomes `[masked]`; review R16 S1-5), whitespace, the text of the
  identifier elements `common:path`, `common:uri`, `common:host`, `common:external-id-type`,
  `common:external-id-value`, `common:external-id-normalized`, `common:external-id-relationship`,
  `common:disambiguated-organization-identifier`, `common:disambiguation-source`, the values of the
  attributes `path`, `put-code`, `visibility`, `display-index` and of namespace declarations, and
  the XML declaration. Replaced by `[masked]`: every other text run (names, titles, organization
  names, biographies, keywords; a stray `<` stays inside its text run), every other attribute
  value, comments, CDATA outside an identifier element, other processing instructions and DTD
  declarations. `excerptTruncated` is true when the masked record is longer than 240 characters.
  Test: `HP1bSuite` "HP1b item 5: …" (a fixture-style record without its own namespace
  declarations, with given, family, credit and other names, a CDATA section, a comment and a free
  text attribute; and a malformed record with a stray `<` and an unqualified tag); `OrcidJobSuite`
  "R16 S1-3a, S1-2, S1-4: …" (the job writes exactly `maskedExcerpt` of each raw record, no name
  reaches an excerpt or reason) and "R16 S1-5, S1-7: …". The `reason` text is not masked (review
  R16 S1-2): an XML parse error is the fixed text `XML parse error at line L, column C (parser
  message withheld: it can quote record text)`, a name that does not normalize is the fixed text
  `name: the public name does not normalize under name-norm (name withheld)`; other ORCID reasons
  quote identifiers and element names only. **Residual:** a `SCHEMA_FAILURE` reason from core
  validation of the built records is core's message (at most five errors), which could quote a
  field value; core's validators check identifiers and shapes, so this is not expected to carry a
  name, but it is not masked.
- **The DS1 malformed fixture** (`orcid/phase4/malformed/…`): each of its six cases is rejected
  once, with `MALFORMED_KEY` (bad check character), `MALFORMED_KEY` (lower-case `x` still wrong),
  `MISSING_KEY`, `RECORD_PATH_MISMATCH`, `MALFORMED_DOI`, `XML_PARSE_ERROR`; the Phase 3 malformed
  fixture's five cases likewise. Tests: `OrcidNormalizerSuite` "ORCID malformed fixture (Phase 4):
  …", "(Phase 3): …"; in the pipeline `ExactIdentifierSuite` "orcid-normalize: …".
- **Mapping** (`PersonRecord`, source `ORCID`, the source's own provenance):
  - `sourceRecordId`: the iD in its §2.1 normal form.
  - `givenNames`, `familyName`: `person:person/person:name/personal-details:given-names`,
    `family-name`, **stored after surrounding whitespace is stripped** (`String.strip`, inner text
    unchanged; a stated deviation from §5.9 "as the source gives it", R15a NIT-4); null when absent
    or blank. **`rawName` (`orcid-raw-name-v1`)**: given
    names + one space + family name when both exist, otherwise the one that exists;
    `normalizedName` = core `name-norm-v1`.
  - `employmentOrganizations`: `common:organization/common:name` of every
    `employment:employment-summary` under `activities:employments` (document order, stripped, blank
    names left out). Educations, services, memberships and so on are not employers and are not read.
    An organization ID (`common:disambiguated-organization-identifier`) is an
    `UNSUPPORTED_NAMESPACE` unsupported identifier, label `common:disambiguation-source` (`ROR`,
    `RINGGOLD`, `GRID`, …), path
    `activities-summary.employments.employment-summary[e].organization.disambiguated-organization.disambiguated-organization-identifier`
    (`e` 0-based among the record's employment summaries).
  - `claimedWorks`: one per `activities:works/activities:group` (document order, `k`). `title` and
    `year` from the group's first `work:work-summary` (`work:title/common:title`,
    `common:publication-date/common:year`, a 4-digit year in 1000..9999, else null). External IDs
    from the group's own `common:external-ids/common:external-id` (index `x`; the ORCID 3.0 group
    IDs are the union of its summaries' IDs, so the per-summary copies are not read; this is the
    reference rule, see "Non-canonical identifiers"): a type (stripped, matched
    case-insensitively) that is a core namespace key with a valid value becomes an `ExternalId` in
    its normal form, its relationship the stripped `external-id-relationship`, or the token
    `unspecified` when absent or blank. Any other type is `UNSUPPORTED_NAMESPACE` (`rawNamespace` =
    the type **after surrounding whitespace is stripped**, case kept, a stated deviation from §5.6
    "as the source gives it", R15a NIT-4; `external-id-value` when the type is empty); an invalid
    value in a core namespace other than `doi` is `INVALID_FOR_NAMESPACE`; both at
    `activities-summary.works.group[k].external-ids.external-id[x].external-id-value`, `rawValue`
    verbatim (an organization identifier's `rawValue` is stripped). A blank value is not an
    identifier and is left out.
  - **The `unspecified` token (R15a NIT-3).** Core requires one non-empty token per external ID, so
    the stored `ClaimedWork.relationships` entry of an absent relationship is `unspecified`. The
    occurrence decision is made on the source element, not on that token: absent gives no
    occurrence (counted), while a source that literally writes `unspecified` is a given
    relationship and gives a `RELATED_WORK_ID`. Only the stored person record cannot tell the two
    apart (documented collision; ORCID 3.0 enumerates `self`, `part-of`, `version-of`, `funded-by`,
    so it needs out-of-schema data). **`self`** is matched exactly (case-sensitive) after
    surrounding whitespace is stripped: ` self ` is `self`, `SELF` is a different, verbatim
    relationship (`RELATED_WORK_ID`). Test: `HP1bSuite` "HP1b item 7: …".
  - **Occurrences** (job 3's input): `RECORD_ID` (`orcid`) at `orcid-identifier.path`
    (`sourceWorkId` null, §5.8); each claimed ID in a work namespace (`doi`, `arxiv`, `dblp`,
    `openalex` W) is `CLAIMED_WORK_ID` (relationship `self`) or `RELATED_WORK_ID` (any other given
    relationship, for example `part-of`, `version-of`) at its path. **Claimed IDs in other
    namespaces** (`orcid`, `dblp-pid`, `openalex` not W) **stay on the person record only and never
    become occurrences** (CD2). A work ID without a relationship gives no occurrence
    (neither claim nor relation is known) and is counted in `ScholarChain.Orcid` /
    `CLAIMED_IDS_WITHOUT_RELATIONSHIP`.
  - **Personal data:** names and employer names only; keywords, biographies, emails, addresses,
    other names and other free text are never read (test: no keyword text in any record); reject
    excerpts are masked (above). Committed samples are synthetic.
- **Counters.** `ScholarChain` (`INPUT = ACCEPTED + REJECTED + DUPLICATE`), `ScholarChain.SourceRecords`
  / `ORCID`, `ScholarChain.RejectReason`, `ScholarChain.Output` / `PERSON_RECORDS`,
  `UNSUPPORTED_IDENTIFIERS`, `IDENTIFIER_OCCURRENCE_LINES`, `ScholarChain.NonCanonicalId` /
  `ORCID:<namespace>`, `ScholarChain.Orcid` / `CLAIMED_IDS_WITHOUT_RELATIONSHIP`,
  `SPLITS_WITHOUT_RECORDS` (map splits with no `record:record` start) and `FILES_WITHOUT_RECORDS`
  (such a split that was the whole file; review R16 S1-1).
- **Outputs.** Curated `person-records/source=orcid/snapshot=<S>/run=R/` and
  `unsupported-identifiers/source=orcid/…`, rejects `{root}/rejects/orcid-normalize/run=R/`; the
  working `_work/…/orcid-normalize/occurrences/source=orcid/snapshot=<S>/` is kept (job 3's input,
  `_SUCCESS` added by the driver).
- **Tests.** `OrcidNormalizerSuite` (unit: both malformed fixtures, the non-canonical fixture, the
  golden `PersonRecord` of `0000-0000-0001-1042` with its three unsupported external-id types, the
  other summaries, crafted records for relationships, non-work namespaces, a missing relationship,
  an organization ID and a missing name, the split reader); `ExactIdentifierSuite`
  "orcid-normalize: …" (pipeline: person records, rejects, unsupported identifiers, counters);
  `OrcidJobSuite` (local runner on crafted records: "R16 S1-3b: a RECORD_PATH_MISMATCH reject never
  knocks out the valid record of its iD", masked excerpts and fixed reasons with a `SCHEMA_FAILURE`
  name, the DS4 external-id-rule fixture, "R16 S1-1: a file whose records use a default namespace
  is counted, never silent", `OVERSIZE_RECORD` and `UNCLOSED_RECORD`, and "HP2 item 0 (R17
  T2-MINOR-1, T2-NIT-2, 0b): an iD-keyed reject meets the valid record of its iD; a blank
  group-level value is skipped; OVERSIZE and UNCLOSED through the job"); `HP3CarryOverSuite` "HP3
  item 0 (U3-NIT-2): SCHEMA_FAILURE is an id-keyed ORCID reject" pins `IdKeyedRejects`.
- **Residual risks.** Element matching by qualified name assumes the ORCID dump's prefixes
  (`common:`, `person:`, …). The scanner matches the literal `<record:record`, so a file whose
  records use another prefix or a default namespace yields **no record at all** (no reject, no
  `MISSING_KEY`); such input is counted (`FILES_WITHOUT_RECORDS`, `SPLITS_WITHOUT_RECORDS`), not
  read (corrected text, review R16 S1-1). A record with the right record element but other
  prefixes inside reads as empty and is `MISSING_KEY`. `keyGuess` reads only the record's own
  start tag (R16 S1-7). Only employment
  summaries are read as employers. `RELATED_WORK_ID` from ORCID non-`self` relationships has no
  committed fixture; it is tested on crafted records only.

## Job 3: exact identifiers (README Phase 4 job 3; work order HP1)

Code: `jobs/ExactIdentifiersJob.scala`; occurrence builders `common/Identifiers.scala`
(`Occurrences`), `source/SourceOccurrences.scala` (OpenAlex, Crossref), `DblpRecordParser`
(`identifiers`), `OrcidNormalizer`. Contracts: CONTRACTS.md §5.8 (`ExactIdentifierOccurrence`, K1),
§6.1 (the partition sentence), §6.2. No core, contract or stable-ID change.

- **Inputs and graph position.** Run order 7, after `orcid-normalize`, before `candidate-blocking`
  (which does not read it). Its input is the working occurrence lines
  `_work/hadoop/run=R/{dblp-extract|source-normalize|orcid-normalize}/occurrences/source=<k>/snapshot=<S>/part-*`.
  Each normalizer builds the occurrences of a record while it holds the source record, so every
  occurrence carries the **exact source field path** of its value (an `ee[i]` index, `doi` versus
  `ids.doi`, `author.orcid` versus `raw_orcid`, an ORCID `external-id[x]` index) that the curated
  records do not keep; each reducer writes them **only for the retained copy of a record, in the
  same call that writes its curated work or person record**. So the occurrences describe exactly the
  curated works, mentions and person records of the run (tested: `ExactIdentifierSuite` "job 3:
  occurrences agree with the curated records of the run": the `RECORD_ID`s are exactly the curated
  work and person record IDs, the mention ORCIDs are exactly the `AUTHOR_ID` ORCIDs, the `self`
  claimed work IDs are exactly the `CLAIMED_WORK_ID`s). **Deviation from the work order text**
  ("from the curated outputs of jobs 1 and 2"): the curated records do not keep the source field
  path that §5.8 requires ("locates exactly one value"), and Crossref `relation` IDs are in no
  curated record, so job 3 reads the normalizers' working occurrence lines instead.
- **What becomes an occurrence** (every value already in its §2 normal form; validated by core in
  the normalizer, which rejects the record with `SCHEMA_FAILURE` if one fails, and again in job 3's
  mapper):

| Source | `RECORD_ID` | `WORK_ID` | `AUTHOR_ID` (position `i + 1`) | `RELATED_WORK_ID` | `CLAIMED_WORK_ID` |
|---|---|---|---|---|---|
| DBLP | `dblp` key at `key` | every `ee[i]` that is a valid DOI or arXiv link (`DblpLinks`, job 1's link rule), so also DOIs after the first | `author[i].orcid` | — (DBLP `crossref` is not a work ID relation in v1) | — |
| OpenAlex | `openalex` W at `id`, and at `ids.openalex` when that value normalizes to the record's own W ID (one line per occurrence, as for `ids.doi`; review R16 S3-NIT-1) | the work DOI at `doi` and at `ids.doi`: one occurrence per field whose value normalizes to the work DOI (R15b MINOR-4; the field paths differ, so file keys stay unique; an `ids.doi` that differs is not the work DOI and gives none; a work DOI held by neither field, unreachable with the normalizer, fails the record with `SCHEMA_FAILURE` instead of naming a path, R16 S3-NIT-2) | `authorships[i].author.orcid` (read with `J.raw` as job 2 reads it, so a numeric value counts, R16 S4-7; or `authorships[i].raw_orcid`), the `A` ID at `authorships[i].author.id` | — | — |
| Crossref | `doi` at `DOI` | — (the DOI is the record ID) | `author[i].ORCID` | each valid work ID (`doi`, `arxiv`, `dblp`, `openalex` W, by the non-blank text `id-type`) at `relation.<type>[i].id`, the `id` read with `J.raw` as job 2 reads it, so a non-string value that normalizes is an occurrence too (gap h; review R16 S3-MINOR-1) | — |
| ORCID | `orcid` at `orcid-identifier.path` | — | — | claimed IDs with a relationship other than `self` | claimed IDs with relationship `self` |

  **Author index alignment (R15b finding 1, verified).** The OpenAlex and Crossref normalizers turn
  every element of `authorships` / `author` into exactly one mention, in source order, with
  `position = index + 1`, or reject the whole work: a non-object element is `MALFORMED_AUTHORS`, a
  nameless one `EMPTY_AUTHOR`, a name core refuses `SCHEMA_FAILURE`; none is skipped. The
  occurrence builder takes the source index from the mention's position (`position - 1`), so the
  `fieldPath` index, `position`, `mentionId` and the raw value the non-canonical check reads always
  name the same source element. Test: `HP1bSuite` "HP1b item 1: …" (an authorship without IDs
  before one with a non-canonical ORCID, both sources; a nameless or non-object first authorship
  rejects the work).

  Not occurrences (unchanged, counted as before): OpenAlex `referenced_works`, `related_works`,
  `ids.<namespace>` other than `openalex`/`doi`, and the other "not preserved" identifier fields;
  Crossref `reference[].DOI`, `update-to[].DOI`; invalid values (they stay unsupported
  identifiers). Hadoop resolves nothing.
- **Key-value contract.**

| Job | Map input | Map output key → value | Reduce output |
|---|---|---|---|
| `exact-identifiers` | `TextInputFormat` over the occurrence files: (offset, line) | `<namespace>:<value>\t<SOURCE> <snapshot> <sourceRecordId> <fieldPath>` → located canonical line (`Values.located`); `R\t<input URI>\t<20-digit offset>` → `SCHEMA_FAILURE` reject envelope (a line that does not parse or validate) | `exact-identifiers/source=<k>/snapshot=<S>/part-*`, `exact-identifier-groups/part-*`, `exact-identifier-conflicts/part-*`, `rejects/part-*` |

- **Partitioning (CONTRACTS.md §6.1, `RecordKeys.exactIdentifierPartition`).** Partition and
  grouping use the part of the shuffle key before its last tab (`GroupPrefixPartitioner`,
  `GroupPrefixComparator`, policy `fnv1a32-group-prefix-v1`, recorded as
  `exact-identifier-partitioner`): the FNV-1a hash of `<namespace>:<value>` modulo the reduce-task
  count. So **every occurrence of one identifier, in every output directory, is in one part file with
  the same part number**, and one reduce call sees every occurrence of one identifier across all
  sources and snapshots (the duplicate and conflict counters below need nothing else). Values arrive
  sorted by the rest of the key (secondary sort); within one output directory this is the file key
  order `<namespace>:<value> <sourceRecordId> <fieldPath>`, because the tab and the space sort below
  every character a key part can hold. Reduce tasks: `reduceTasksFor("exact-identifiers")`.
- **Copies.** Lines with the same (source, snapshot, file key) are decided together: identical ones
  merge (`DUPLICATE_RECORDS` += copies - 1), different ones are all rejected with `RECORD_CONFLICT`
  (`CONFLICT_RECORDS`). The normalizers write one line per retained record and field path, so
  neither happens on a normal run.
- **K1: no group or conflict record.** Counters (group `ScholarChain.ExactIdentifiers`):
  `OCCURRENCES` (lines written), `NS:<namespace>` (per namespace), `<namespace>:<RELATION>` (per
  namespace and relation; at most 6 × 5), `KEYS` (distinct `<namespace>:<value>` of the run),
  `DUPLICATE_KEYS` (keys carried by more than one (source, source record)), `CROSS_SOURCE_KEYS`
  (keys seen in more than one source), `CONFLICT_KEYS` and its two kinds: `WORK_ID_CONFLICT_KEYS`
  (`WORK_ID_SHARED`: the key is the `RECORD_ID` or `WORK_ID` of two or more records of one source
  snapshot, for example the DBLP fixture's `DupDoiA24`/`DupDoiB24` DOI) and
  `AUTHOR_ID_CONFLICT_KEYS` (`AUTHOR_ID_REPEATED`: one author ID at two or more positions of one
  work). These are the conflicts the job can see cheaply in one reduce call; whether two records
  are the same entity is decided by entity resolution (P4-2). Bounds (R15b MINOR-2, MINOR-3):
  `TRACKING_CAPPED_KEYS` (keys whose distinct records exceeded the tracking cap),
  `UNTRACKED_OCCURRENCES` (occurrences written but not tracked because their record was beyond the
  cap), `CONFLICT_REPORT_OMITTED` (conflict keys counted in `CONFLICT_KEYS` but not listed in the
  conflict report). Shared groups: `ScholarChain` (`INPUT = ACCEPTED + DUPLICATE + REJECTED`),
  `ScholarChain.RejectReason`. At most 10 + 23 (one per reject code) + 46 (1 + 6 + 30 + 9 in
  `ScholarChain.ExactIdentifiers`) = 79 counters, under the 120 limit.
- **Per-identifier memory bound (R15b MINOR-2; `IdentifierGroupTracker`).** One reduce call tracks
  at most `scholarchain.hadoop.exact-identifiers.max-tracked-records` (default **10 000**, at least
  2) distinct (source, source record) pairs per identifier, in shuffle order (source, snapshot,
  record ID, field path). Beyond the cap every occurrence is still written and counted
  (`OCCURRENCES`, per namespace and relation), but its record is not tracked: `records` stops at
  the cap and the report line has `recordsCapped: true`. `WORK_ID_SHARED` keeps at most two holders
  per (source, snapshot) and `AUTHOR_ID_REPEATED` at most two positions per tracked record, which
  is all either check needs, so duplicate and conflict detection are exact over the tracked
  records. Memory per call is O(cap) strings, independent of the number of occurrences (sources and
  relations are bounded by their enumerations). Copies of one file key are still held together to
  be decided (bounded by the copies of one record line). Test: `HP1bSuite` "HP1b item 2: …"
  (unit) and "HP1b items 2 and 3: …" (local runner, cap 3, one DOI on five records).
- **Reports (`exact-identifier-group-v1`, hadoop-owned, for humans).**
  `{root}/reports/hadoop/run=R/exact-identifier-groups/`: the largest duplicate groups, at most 50
  per reduce task, ordered by record count (descending) then key; `exact-identifier-conflicts/`:
  the conflict keys in key order, **at most
  `scholarchain.hadoop.exact-identifiers.max-conflict-lines` (default 1 000) lines per reduce
  task** (R15b MINOR-3); `CONFLICT_KEYS` counts every conflict key and `CONFLICT_REPORT_OMITTED`
  the unlisted ones. Fields: `format`, `key`, `namespace`, `records`, `occurrences`, `sources`,
  `relations`, `conflicts`, `recordIds` (`<SOURCE>:<sourceRecordId>`, at most 20, sorted),
  `recordIdsTruncated`, `recordsCapped` (additive, HP1b: `records` is the tracking cap and the
  conflict checks cover the tracked records only). One line per listed key; each report is
  bounded per reduce task. Test: `HP1bSuite` "HP1b items 2 and 3: …" (cap 1, four conflict keys).
- **Compression and files.** Map output `DefaultCodec`; final output gzip JSON Lines through
  `JsonLinesOutputFormat`; `_SUCCESS` last in every destination. Curated
  `exact-identifiers/source=<k>/snapshot=<S>/run=R/` (one directory per source snapshot read);
  rejects `{root}/rejects/exact-identifiers/run=R/`.
- **Determinism.** The shuffle key and the prefix partition fix every line's part file and order;
  copies of one key are sorted by input URI and offset before they are decided; reports are written
  in key order (conflicts) or sorted (largest groups); no task shares state. Rerunning the job on
  the same inputs gives byte-identical occurrence and report files and equal counters
  (`ExactIdentifierSuite` "job 3: determinism: …"). `LocalSampleRun` itself compares nothing: it
  runs the pipeline once and prints the summary; a two-run comparison means running it twice into
  two scratch directories and comparing the data files outside it (corrected, review R16
  S5-NIT-5).
- **Tests** (`ExactIdentifierSuite`, on the shared Phase 4 run with two reduce tasks): every relation
  kind on the fixtures (Crossref `relation` arXiv as `RELATED_WORK_ID`, ORCID claimed IDs, the DBLP
  shared DOI, `AUTHOR_ID` `am1:`); every line validates and is canonical; files sorted by file key
  and keys unique per directory; partition contiguity (one identifier, one part file, the FNV part
  number, both reduce tasks used); counters reconcile (occurrences = sum per namespace = sum per
  relation = accepted lines = the normalizers' `IDENTIFIER_OCCURRENCE_LINES`; keys, duplicate and
  cross-source keys recomputed from the lines); agreement with the curated records; the reports;
  determinism. Unit: `OrcidNormalizerSuite`. HP1b: `HP1bSuite` (author index alignment, both DOI
  locations, the tracking and conflict report caps, masked ORCID excerpts, the relationship token).
  Review R16: `ExactIdentifierSuite` "job 3 (R16 S3-MAJOR-1): crafted inputs: mapper
  SCHEMA_FAILURE, identical-copy merge, differing-copy RECORD_CONFLICT (rejects, counters,
  output)" (local runner on crafted occurrence files: 6 lines = 2 accepted + 1 duplicate + 3
  rejected; both conflicting copies rejected at their own input and line offset; neither written);
  "R16 S3-MINOR-2: curated agreement: …" (OpenAlex `A` and `dblp-pid` author IDs against
  `sourceAuthorIds`, every `WORK_ID` back to a curated work or a DBLP `ee`, ORCID non-`self`
  relations as `RELATED_WORK_ID`, `CLAIMED_WORK_ID` including `openalex` W); "R16 S5-MINOR-2: …"
  (ORCID and job 3 rejects, kept occurrences, reports and `_SUCCESS`); "R16 S5-MINOR-3: …" (the
  manifest's HP1 policy versions, reduce-task entries, ORCID inputs and upstream snapshots);
  `SourceOccurrenceSuite` (S3-MINOR-1, S3-NIT-1, S3-NIT-2).
- **Tracked records and the listed-records flag (review R16 S3-NIT-3, S3-NIT-4).** A tracked record
  is `<SOURCE>:<sourceRecordId>` without the snapshot: one record read from two snapshots of a run
  counts once in `records` and `recordIds` (the conflict checks stay per snapshot).
  `recordIdsTruncated` compares `records` with 20 (`ListedRecords`); with a configured tracking cap
  of 20 or less it stays false even when `recordsCapped` is true, so read `recordsCapped` there.
- **Residual risks.** For an identifier carried by more records than the tracking cap, `records`
  is a lower bound and a conflict among untracked records only is not seen (counted by
  `TRACKING_CAPPED_KEYS` and `UNTRACKED_OCCURRENCES`, flagged by `recordsCapped`). Conflict keys
  beyond the report cap are counted, not listed. DBLP `crossref` keys, OpenAlex `referenced_works` and
  `related_works` are not occurrences (no approved relation names them). The Crossref
  `RELATED_WORK_ID_NOT_PRESERVED` diagnostic is unchanged although the IDs are now preserved as
  occurrences (its counter describes the work record).

## Job 4: researcher and work blocking (README Phase 4 job 4; work order PD1)

### Job numbering

README job numbers and the internal MapReduce job names differ. Run order is the order below.

| Run order | Internal job (`JobReport.name`) | README Phase 4 job |
|---|---|---|
| 1 | `dblp-extract` | job 1 (DBLP record extraction) |
| 2 | `source-normalize` | job 2 (external source normalization) |
| 3 | `source-rekey` | job 2 (re-keyed curated records, including `work-topics` and `source-mention-attributes`, HP2) |
| 4 | `mention-teams` | job 1 (DBLP curated author mentions and attributes, re-keyed) and job 6 (teams of every source, HP2) |
| 5 | `mention-pairs` | job 6 (author-paper records and coauthor pair candidates of every source) |
| 6 | `orcid-normalize` | job 2 for ORCID (person records; HP1) |
| 7 | `exact-identifiers` | **job 3 (exact identifier keys, duplicate and conflict counters; HP1)** |
| 8 | `candidate-blocking` | **job 4 (researcher and work blocking)** |
| 9 | `candidate-refine` | job 4 (`refine-then-chunk-v1`: refined blocks of oversize blocks; HP3; skipped under the other policies and when no block is oversize) |
| 10 | `candidate-member-join` | job 5 (join of block members with their curated records) |
| 11 | `candidate-pair-features` | job 5 (pairs within blocks, preliminary features) |
| 12 | `match-candidates` | **job 5 (`MatchCandidate` records, de-duplicated across blocks)** |

README job 3 is described in "Job 3: exact identifiers" above; job 7 (graph export) is the curated
layout itself. README job 5 is described in "Job 5: candidate feature construction" below. Before
HP1 the run order had nine jobs; `orcid-normalize` and `exact-identifiers` were inserted after
`source-rekey`, so the later jobs moved two places (their names did not change). Work order HP2
moved `source-normalize` and `source-rekey` before `mention-teams` and `mention-pairs` (run order
2 to 5 permuted), so that the team jobs read every source's works; the other positions did not
change. Work order HP3 inserted `candidate-refine` after `candidate-blocking` (the three job 5
jobs moved one place).

### Design

- **Inputs** (all curated, all of this run, listed by the driver with their role; the mapper never
  infers a role from path text and fails its setup on an unlisted file): DBLP author mentions and
  works (README job 1, internal jobs `dblp-extract` and `mention-teams`:
  `author-mentions/source=dblp/…`, `works/source=dblp/…`), OpenAlex and
  Crossref author mentions and works (README job 2: `…/source=openalex|crossref/…`). Every
  snapshot of the run is read; the same entity read from two snapshots is one block member.
- **Entity kinds blocked:** author mentions (`am1:` IDs) for `MENTION_MENTION`, source works
  (`sw1:` IDs, `StableIds.sourceWork(source, sourceRecordId)`) for `WORK_WORK`. No person records
  (`MENTION_PERSON_RECORD` waits for X2, deferred); no cross-kind block.
- **Block-key functions** (all from core `BlockingKeys`, `blocking-keys-v1`, CONTRACTS.md §2.3;
  the refined keys of `refine-then-chunk-v1` are Hadoop-defined, below, and are used only inside
  oversize blocks):
  - mentions: `name-surname-initial-v1` of `rawName` (`BlockingKeys.surnameInitial`); a name
    without a surname token gets no key (counted);
  - works: `title-prefix<n>-v1` of `title` (`BlockingKeys.titlePrefix`, `n` =
    `blocking.title-prefix-words`) and every `title-token-v1` of `title`
    (`BlockingKeys.titleTokens`, minimum length `blocking.title-word-min-length`); a title without
    a usable word gets no prefix key, a title without a long enough word no token key (counted).
    For a DBLP work the input of both functions is `DblpRecordParser.titleNormalizationInput` of
    `title` (`BlockingJob.titleKeyInput`; work order HX7, review R22 F3-MINOR-1), the same input
    as its `normalizedTitle`: the stored DBLP title is already decoded by the XML parser, so core's
    title rule must not decode it again or strip decoded `<…>` text as markup (XML `&lt;b&gt;` is
    the text `<b>`, whose word `b` is kept). Before HX7 the stored title went to the rule directly,
    so for such titles the keys disagreed with `normalizedTitle`. OpenAlex and Crossref titles are
    stored as published and go through the rule unchanged. Tested by BlockingSuite "HX7 (R22
    F3-MINOR-1): …". Sample impact: the 14 split-stress works whose title holds escaped markup
    gain `title-token-v1:inproceedings`, which adds 91 pair occurrences and no candidate in the
    default-policy sample run (MatchCandidate `blockKeys` of those pairs change).
  - Not emitted as core keys outside oversize blocks (README lists them as blocking signals):
    coauthor context, year, venue, affiliation and source keys. Inside an oversize block,
    `refine-then-chunk-v1` uses Hadoop-defined coauthor and year keys (below). Year, venue,
    affiliation and coauthor overlap are otherwise left to the deterministic features of PD2,
    inside the blocks above; a further key function would be a new Hadoop-defined function under
    the §2.3 syntax with its own version.
- **Key-value contract.** Map input: `TextInputFormat` lines of the listed files. Map output:
  `B\t<candidateKind>\t<block key>\t<entity ID>` → the member as one canonical JSON line
  (`block-member`: `id`, `source`, `sourceRecordIds`, `snapshots`); `R\t<input URI>\t<20-digit
  offset>` → a reject envelope (`SCHEMA_FAILURE`: a line that is not a valid core `AuthorMention`
  or `WorkRecord`). A block key never contains a tab or a control character (§2.3 syntax), so the
  key is unambiguous.
- **Partitioning and grouping (secondary sort).** The group of a key is the key without its last
  tab-separated field (`B\t<kind>\t<block key>`; `R\t<input URI>`). Partition = FNV-1a 32-bit of
  the UTF-8 bytes of the group (`GroupPrefixPartitioner`), modulo
  `HadoopConfig.reduceTasksFor("candidate-blocking")`; the grouping comparator compares groups
  only (`GroupPrefixComparator`). The sort is Hadoop's byte order of the whole key, so one reduce
  call receives one block with its members **sorted by entity ID**, and copies of one entity are
  adjacent. Because no block-key character sorts below the tab, the members of one group are
  contiguous in the sort.
- **Bounded reducer memory.** The reducer streams one block: it keeps at most `max-block-size` + 1
  members, never the whole block, so a pathological common-name or title block cannot exhaust a
  reducer's memory. It still reads every member of the block (a hot key costs that reducer I/O;
  residual risk below).
- **Compression:** map output `DefaultCodec` (as every job); output gzip JSON Lines.
- **Oversize-block policy** (`oversize-block-policy`, CONTRACTS.md §8.1; P4-9). A block of `n`
  distinct members implies `n(n-1)/2` candidate pairs. When `n <= max-block-size` the block is
  written whole (`subBlock` 1, `oversize` false). When `n > max-block-size` it is an **oversize
  block**: counted (`OVERSIZE_BLOCK`), listed in the `oversize-blocks` report, and handled by the
  configured policy:
  - `chunk-sorted-v1`: the members, in entity-ID byte order, are cut into consecutive sub-blocks
    of exactly `max-block-size` members (the last one shorter); each sub-block with at least 2
    members is written (`subBlock` 1, 2, …, `oversize` true). Pairs inside a sub-block are
    emitted; every pair across two sub-blocks is **not emitted** (and a last sub-block of one
    member emits none). Deterministic: the order is the byte order of stable IDs.
  - `skip-oversize-v1`: nothing of the block is written; all `n(n-1)/2` pairs are not emitted.
  - `refine-then-chunk-v1` (**the default** since work order HP3, `BlockPolicy.Default`; D1 item
    6): nothing of the block is written by this job; its members go to `candidate-refine`
    (section "`refine-then-chunk-v1`" below), and the block's pairs are counted as deferred.
  - Any other name (including the configuration example's placeholder) is **rejected at job
    setup**: `HadoopPipeline.run` fails before it writes the run manifest or runs any job, and the
    reducer's `setup` fails on an unknown name as a second guard.
  - **Loss accounting (P4-9):** per block, `pairsImplied = n(n-1)/2`, `pairsEmitted` = sum of
    `c(c-1)/2` over written sub-blocks, `pairsNotEmitted = pairsImplied - pairsEmitted`, in the
    `oversize-blocks` report line and summed in the counters `CANDIDATE_PAIRS_IMPLIED`,
    `CANDIDATE_PAIRS_EMITTED`, `CANDIDATE_PAIRS_NOT_EMITTED_BY_POLICY`. Pairs are counted per
    block, before any de-duplication across blocks (one work pair can share several title-token
    blocks); PD2 de-duplicates candidates.
- **Output.** A hadoop-owned **working output**, not a curated record and not a core contract:
  `{root}/_work/hadoop/run=R/candidate-blocking/blocks/part-r-NNNNN.jsonl.gz` (not moved; the
  driver creates `blocks/_SUCCESS` after the job succeeded, so PD2 can check completeness), format
  `candidate-block-v1`, one line per written (sub-)block: `format`, `runId`, `candidateKind`,
  `blockKey`, `keyFunction` (the part before `:`), `subBlock`, `oversize`, `policy` (the configured
  policy name), `memberCount`, `members` (sorted by `id`; each with its `source`,
  `sourceRecordIds` and `snapshots`, so every member carries its provenance). Lines are sorted by
  (`candidateKind`, `blockKey`, `subBlock`) within a part file. It is the input of PD2 (README
  job 5), which writes `MatchCandidate` records; this job writes no `MatchCandidate`, score,
  confidence, threshold or decision (P4-2).
- **Reports** under `{root}/reports/hadoop/run=R/`:
  - `oversize-blocks/` (`oversize-block-v1`): one line per oversize block: `format`, `runId`,
    `candidateKind`, `blockKey`, `blockSize`, `maxBlockSize`, `policy`, `subBlocksWritten`,
    `pairsImplied`, `pairsEmitted`, `pairsNotEmitted`;
  - `largest-blocks/` (`largest-block-v1`): each reducer's 10 largest blocks (size descending,
    then kind and key byte order): `format`, `runId`, `candidateKind`, `blockKey`, `blockSize`,
    `oversize`, `pairsImplied`, `pairsEmitted`, `pairsNotEmitted`; the driver merges them into the
    run's 10 largest blocks, `largestBlocks` in `counters.json`, and sets the derived counter
    `ScholarChain.Blocking` / `LARGEST_BLOCK_SIZE` of the job report (a driver-derived value, not
    a Hadoop counter, because Hadoop counters only sum);
  - rejects in `{root}/rejects/candidate-blocking/run=R/` (`reject-v1`, `line-offset=<n>`). The
    reducer streams the rejects of one input file in line-offset order (the secondary sort orders
    them), holding none beyond the one being written (review R8-MINOR-1).
  - **Bounded driver lists (review R8-MINOR-3).** The driver streams the `oversize-blocks` report
    and keeps only the 10 largest (`BlockingJob.ListedOversizeBlocks`; size descending, then kind
    and key byte order; at most 40 held while streaming, trimmed to 10 on reaching 40 since work
    order HX5, R21 M3-NIT-2): `counters.json` carries those as
    `oversizeBlocks`, the total as `oversizeBlockCount` and the report directory as
    `oversizeBlocksReport` (additive fields of `hadoop-run-report-v1`); the summary prints the
    same. Every oversize block stays listed in the report directory.
- **Counters.** `ScholarChain`: `INPUT_RECORDS` (lines read) = `ACCEPTED_RECORDS` (records
  parsed) + `REJECTED_RECORDS`; `OVERSIZE_BLOCK` (oversize blocks); `DUPLICATE_RECORDS` (extra
  copies of one entity in one block, merged; provenance unioned); `EMITTED_PAIRS` (=
  `CANDIDATE_PAIRS_EMITTED`) and `CONFLICT_RECORDS` (0: no conflict path), see job 5 "Counters"
  for the mapping of the README-named counters (review R9-MINOR-2). `ScholarChain.Blocking`:
  `MENTION_RECORDS`, `WORK_RECORDS` (accepted per role), `BLOCK_KEYS` (entity-key emissions),
  `MENTIONS_WITHOUT_KEY`, `WORKS_WITHOUT_PREFIX_KEY`, `WORKS_WITHOUT_TOKEN_KEY`, `BLOCKS`
  (distinct block keys), `SINGLETON_BLOCKS`, `BLOCKS_WRITTEN` (written block lines, sub-blocks
  included), `OVERSIZE_BLOCKS`, `MEMBERS_IN_OVERSIZE_BLOCKS`, `CANDIDATE_PAIRS_IMPLIED`,
  `CANDIDATE_PAIRS_EMITTED`, `CANDIDATE_PAIRS_NOT_EMITTED_BY_POLICY`, plus the derived
  `LARGEST_BLOCK_SIZE`. `ScholarChain.BlockKeyFunction`: emissions per key function name (at most
  3). `ScholarChain.BlockSize`: blocks per size bucket (the team-size buckets). Identity:
  `CANDIDATE_PAIRS_IMPLIED = CANDIDATE_PAIRS_EMITTED + CANDIDATE_PAIRS_NOT_EMITTED_BY_POLICY`.
- **Determinism.** No task shares mutable state; the reducer's state is per task and per block;
  member order is the sort order; two runs of one input give byte-identical block and report files
  for one run ID (tested).
- **Residual risks.** A hot block key still sends all its members to one reducer (I/O skew, not
  memory); `chunk-sorted-v1` cuts by stable-ID order, which is unrelated to similarity, so the
  emitted pairs of an oversize block are an arbitrary but deterministic subset; the per-block pair
  counts include pairs repeated across blocks.
- **Tests** (`BlockingSuite`): key functions ("job 4 keys: …", two tests), the group prefix, the
  policy names and the rejection of unknown names, the policies exactly at `max-block-size`, one
  over, and very large (200 003 members, at most `max-block-size` + 1 held), merging of copies of
  one entity; a local-runner run over the Phase 4 DBLP fixtures (records, giant team, common-name
  cluster) and the OpenAlex and Crossref Phase 4 fixtures with `max-block-size` 40: every block
  equals an independent recomputation from the curated records, the common-name block
  `name-surname-initial-v1:placeholder a` is oversize with its loss reported, the giant team's
  1000 mentions are singleton blocks, counters and loss balance, `counters.json` carries the
  blocks; determinism (the job rerun on the same curated files gives byte-identical blocks and
  reports); `skip-oversize-v1`; an unknown policy fails before any output. Since PD2 the
  recomputation selects keys directly from core `BlockingKeys`, not through the job's own
  `mentionKeys`/`workKeys` (review R8-NIT-4), and "job 4: a SCHEMA_FAILURE reject …" covers the
  reject path (R8-MINOR-2). Since PD3: "R9-NIT-2: job 4 rejects of one input file are written in
  line-offset order" (five rejects in one file, three in another, read in part-file order without
  re-sorting) and "R9-MINOR-2: job 4 EMITTED_PAIRS = CANDIDATE_PAIRS_EMITTED; CONFLICT_RECORDS is
  0"; the local-runner run is shared with `MatchCandidateSuite` (R9-MINOR-4).

### `refine-then-chunk-v1` (work order HP3; D1 item 6, approved 2026-11-12)

README job 4: "A giant reducer group … must include maximum block size, fallback keys, counters,
and a policy for oversize groups"; P4-9. `chunk-sorted-v1` cuts an oversize block by stable-ID
order, which has nothing to do with similarity. `refine-then-chunk-v1` first re-blocks the members
of an oversize block with more specific, Hadoop-defined keys (CONTRACTS.md §2.3 allows Hadoop
functions under the same syntax: coauthor context, year, …), and only cuts what is still oversize.
It is the default policy (`BlockPolicy.Default`, used by `LocalSampleRun`); `chunk-sorted-v1` and
`skip-oversize-v1` stay as named alternatives, and any other name still fails at setup. (The core
example configuration names `chunk-sorted-v1`; it is core-owned and unchanged.)

**Refined key functions** (`RefineKeys`, every key checked with `BlockingKeys.syntaxError`, every
function name carries its version; recorded in the run manifest as `refine-key-functions`):

| Level | Kind | Function | Value | No key when |
|---|---|---|---|---|
| 1 | mention | `name-given-surname-v1` | every given token, then the surname, separated by spaces: the name split exactly as core `surnameInitial` splits it (core `name-norm-v1`, core blocking fold, a trailing DBLP suffix ignored, comma order, tokens keep letters and digits). `Jan van der Berg` → `jan van der berg`; `van der Berg, Jan` → `jan berg`; `Alex Placeholder 0001` → `alex placeholder` | no given token, no `name-surname-initial-v1` key, or (a guard) a split whose surname and first initial differ from core's key, so a refined block always lies inside its original block |
| 1 | work (in a `title-token-v1` or a `title-prefix<n>-v1` block) | `title-token-pair-v1` | `<t1>\|<t2>`: the two rarest distinct title tokens of the work (its `title-token-v1` values), rarest by the run's global `title-token-v1` block size (a token in no block of 2 or more counts as 1), ties by UTF-8 byte order; written in byte order. **Year-free** (human decision 2, 2026-11-14) | fewer than 2 distinct tokens (single-token titles) |
| 2 | mention | `name-coauthor-v1` | `<own surname-initial value>\|<coauthor surname-initial value>`, one key per other author of its team that has a `name-surname-initial-v1` key (sorted, distinct: two coauthors with one surname-initial key give one key); only for teams that are not oversize (2 authors up to `oversize-team-threshold`, the rule of `mention-teams`, `Teams.isOversize`) | no coauthor with a key, or an oversize team |
| 2 | work in a `title-token-v1:<t>` block | `title-token-year-v1` | `<t>\|<year>` (the year companion of the original block) | no year |
| 2 | work in a `title-prefix<n>-v1:<words>` block | `title-prefix-year-v1` | `<words>\|<year>` (the same companion for prefix blocks, so both kinds of title block refine alike: year-free level 1, year level 2) | no year |

**Work key order (human decision 2 of 2026-11-14, work order HX3).** HP3 used the year key as the
work level 1, which dropped every cross-year work pair of an oversize title block (the sample run
gave 1414 `WORK_WORK` candidates against 11 243 under `chunk-sorted-v1`). The work level 1 is now
the year-free `title-token-pair-v1`; the year companion is used only as level 2, inside a level-1
group that is still oversize, and `chunk-sorted-v1` is the last fallback. Prefix blocks follow the
same order (the token pair is a property of the work, not of the block, so it serves both block
kinds; the level-1 group stays scoped inside its original block through `parents`). A work with a
single-token title has no level-1 key and is chunked under the original key (counted in
`MEMBERS_WITHOUT_LEVEL1_KEY`). This changes the key order inside the D1 key set, not a contract.
The mention keys are unchanged.

**Prefix length (review V1-NIT-1).** `title-prefix-year-v1` does not repeat the prefix length `n`
of `title-prefix<n>-v1`: `n` is one run parameter (`blocking.title-prefix-words`, recorded in the
run manifest's `parameters`), so every prefix key of one run has the same `n`, and every written
block of this function carries the original key with its `n` as the first of its `parents`.

**Data flow (one extra MapReduce pass, for oversize members only):**

- `candidate-blocking` under this policy: the mapper adds a `refine` field to each map-output
  member (`MemberRefine`: mention `name`; work `year` and `tokens`), and for each work of 2 to
  `oversize-team-threshold` authors emits one **coauthor context** per author with a key, keyed
  next to that author's mention member (`B\tMENTION_MENTION\t<author's surname-initial key>\t<am1:
  ID>\u0001c`, value `C<am1: ID>\t<JSON coauthor keys>`; the suffix sorts right after the member's
  copies). The reducer folds each context into the preceding member of the same ID
  (`COAUTHOR_CONTEXTS_ATTACHED`) and drops one without its mention (`COAUTHOR_CONTEXTS_UNMATCHED`,
  for example a name whose key differs between the work and the mention file). Copies of a member
  merge commutatively (byte-order minimum of `name` and `year`, union of lists), so the order of
  equal keys does not matter. A block of at most `max-block-size` is written as before, **without**
  the `refine` field (`BlockMember.written`), so the `blocks/` lines keep their format. An oversize
  block writes no block line: each member, as it streams, goes to `_work/…/candidate-blocking/
  oversize-members/part-*` (`oversize-member-v1`: `format`, `runId`, `candidateKind`, `blockKey`,
  `member` with `refine`), at most `max-block-size` + 1 held. Every `title-token-v1` block of 2 or
  more members writes one `title-token-size-v1` line (`token`, `size`) to `_work/…/
  candidate-blocking/token-sizes/part-*`. Under `chunk-sorted-v1` and `skip-oversize-v1` none of
  this happens (no `refine` field, no context, no hand-over), so their output is unchanged.
- `candidate-refine` (run order 9; skipped when the policy is another or nothing is oversize):
  - Map: each `oversize-member-v1` line (else a `SCHEMA_FAILURE` reject) computes the member's
    level-1 key and, when it has one, its level-2 keys (sorted and distinct, so one member gives
    at most one entry per level-2 key; HX3 item 2); the work level-1 key reads the
    `title-token-size-v1` lines, loaded into a map in the mapper's setup (memory: one entry per
    title token of 2 or more works in the run; the reducer's memory is unaffected). It emits
    `X\t<kind>\t<original block key>\t<l1>\u00010\u0001\u0001<ID>` (one per member; `<l1>` empty
    without a level-1 key) and, with a level-1 key, one `X\t<kind>\t<original block
    key>\t<l1>\u00011\u0001<l2>\u0001<ID>` per level-2 key, each with its `RefineEntry` (`l1`,
    `section`, `l2`, all `l2Keys`, the member without `refine`).
  - Shuffle: `GroupPrefixPartitioner` and `GroupPrefixComparator` (group = `X\t<kind>\t<original
    key>`), so one reduce call is **one original oversize block**, sorted by (level-1 key, section,
    level-2 key, ID): members without a level-1 key first, then each level-1 group with its level-1
    entries before its level-2 entries.
  - Reduce (`RefineSplitter`, pure; memory below):
    1. members **without a level-1 key** are cut by `chunk-sorted-v1` under the original key;
    2. a **level-1 group of at most `max-block-size`** is written whole (level `refine-1`; its
       level-2 entries are skipped);
    3. an **oversize level-1 group** is not written: its members without a level-2 key (the
       residuals) are cut by `chunk-sorted-v1` under the level-1 key, the last residual chunk
       being written when the group's first level-2 entry arrives; each of its level-2 groups is
       written whole (`refine-2`) or, when itself oversize, cut by `chunk-sorted-v1` under the
       level-2 key.
    Written lines go to `_work/…/candidate-refine/blocks/part-*` (`candidate-block-v1`, `policy`
    `refine-then-chunk-v1`, plus `parents` and `refineLevel`: `refine-1`, `refine-2` or `chunk`);
    one `refined-block-v1` line per original block goes to `reports/…/refined-blocks/`.
  - **Reducer memory (HX3 item 3, review V1-MINOR-1).** At most `max-block-size` + 1 entries in
    all buffers together (the level-1 group, the level-2 group and both chunkers), plus the one
    entry being read (the de-duplication below). HP3 documented "at most max + 1 held" but kept
    the residual chunk (up to max - 1 entries) until the end of its level-1 group, while the
    level-2 buffer filled, so about 2 x max could be held. Now the residual chunk is flushed at
    the group's first level-2 entry (every member of the group has been read by then, because the
    sort puts level-1 entries before level-2 entries), and an overflowing buffer is drained into
    its chunker entry by entry. `Summary.maxHeld` measures the total of all buffers after every
    addition; RefineSuite "HX3 item 3 (V1-MINOR-1): …" fails when the total exceeds max + 1.
  - **No member twice in one block (HX3 item 2, raised by review V2).** Entries with equal shuffle
    keys are adjacent; the reducer merges them (provenance and level-2 keys unioned, commutative)
    and counts `DUPLICATE_ENTRIES` (and `ScholarChain` `DUPLICATE_RECORDS`). Job 4 writes one line
    per member and block and the mapper's level-2 keys are distinct, so the count is 0 on pipeline
    output; before HX3 a member whose coauthor-key list repeated a key would have entered one
    level-2 group twice and could have been chunked with itself (a self-pair). Job 5's
    `candidate-pair-features` guards as well (`DUPLICATE_MEMBERS_MERGED`, job 5 "Counters").
    `DUPLICATE_ENTRIES` is asserted 0 on the pipeline run in RefineSuite (work order HX4 item 1).
  - **Copies with different level-2 keys fail the task (work orders HX4 and HX5, reviews W1-NIT-1
    and R21 M6-MINOR-1).** Two guards, on input job 4 does not produce:
    1. *In the merge (HX5).* When two entries with one shuffle key (one member, same section and
       level-2 key) carry different level-2 key lists, compared as sorted distinct sets, the reducer
       fails the task with "copies of member … carry different level-2 key lists". Merging them
       would union the lists in section 0 while their section-1 entries keep one list each, so a
       pair could be counted in several level-2 groups: `pairsEmittedLevel2` inflated, and
       `pairsNotEmittedLevel2` wrong, whether or not it goes below 0 (the review's counterexample,
       where it stays at 1, is RefineSuite "HX5 (R21 M6-MINOR-1): the review counterexample …").
    2. *The `n2 < 0` backstop (HX4).* The merge check cannot see a level-2 entry whose member has
       no level-1 entry in the group (it holds no state per member). When such entries push the
       level-1 group's `pairsNotEmittedLevel2` below 0, the reducer fails the task with "level-2
       pairs not emitted is negative". A smaller excess of that kind leaves the value at 0 or above
       and is not detected; neither guard proves the loss counters right on malformed input.
    On job 4's input neither fires: one entry per member and block, the mapper's level-2 keys
    distinct, and each distinct pair counted at most once (RefineSuite "HX4 (W1-NIT-1), HX5: …").
- **Level order in the run manifest (work order HX4, review W2-NIT-1).** The manifest's free-form
  `parameters` record `refine-work-levels` = `title-token-pair-v1,title-token-year-v1|title-prefix-year-v1`
  and `refine-mention-levels` = `name-given-surname-v1,name-coauthor-v1` (`,` separates levels,
  level 1 first; `|` separates the level-2 alternatives for `title-token-v1` and
  `title-prefix<n>-v1` blocks), under every policy, next to the function set in
  `policyVersions` `refine-key-functions`. HP3 output (year-scoped level 1) and HX3 output differ
  in this order. Core's run-manifest validation checks only that parameter keys are non-blank
  tokens (`Validation.mapKeys`), so this is no contract change (RefineSuite "HP3 pipeline: refined
  blocks are valid …").
- **One threshold reader (work order HX4, reviews W3-NIT-2 and W3-NIT-3).** `mention-teams` and
  job 4's coauthor contexts both read `oversize-team-threshold` through
  `JobKeys.oversizeTeamThreshold`, which has no default and fails the task's setup when the key is
  unset or below 2. The `mention-teams` reducer reads it in every run; the job 4 mapper reads it
  only under `refine-then-chunk-v1` (the only policy with coauthor contexts), so under the other
  policies an unset key does not fail job 4 (work order HX5, R21 M6-NIT-2). Both setups are tested
  against a real Hadoop task context: unset fails, 2 is accepted (MentionTeamsMapperSuite "HX5 (R21
  M1-NIT-3, M6-NIT-2): …"; 1 is also refused by the job 4 mapper under `refine-then-chunk-v1`,
  work order HX7, R22 F2-NIT-3). The pipeline (`HadoopPipeline.runUnsafe`, so every caller, not only
  the driver) also refuses a threshold below 2 before the run manifest or
  any output is written, next to the policy check (HX5, R21 M6-NIT-1; RefineSuite "HX4
  (W3-NIT-3): …"). Before HX4, `mention-teams` defaulted to `Int.MaxValue` and job 4 to 0; the
  driver always set the key, so no output changed. A team of exactly the threshold is tested
  through both jobs: `mention-teams` does not flag it and job 4 writes its coauthor contexts, while
  a larger team is flagged and gets none (RefineSuite "HX4 item 3 (W3-NIT-2): …").
- **Old-policy output pins (work order HX4 item 2).** BlockingSuite "HX4 item 2: chunk-sorted-v1
  block, member, pair and candidate outputs are pinned" pins the line count and the sha256 of the
  lines of `work/candidate-blocks`, `work/candidate-members`, `work/candidate-pairs` and
  `match-candidates` of the shared `chunk-sorted-v1` run (max 40). The `skip-oversize-v1` test
  pins the same four outputs for that policy (job 4 rerun, then job 5 on its blocks), and asserts
  that its blocks are exactly the non-oversize `chunk-sorted-v1` blocks with the policy name
  changed. The digests were taken from the HX4 code. No pre-HP3 output was archived byte for
  byte, so the evidence that HP3 and HX3 left these policies unchanged is indirect. (1) The
  `chunk-sorted-v1` sample-run counts match HP2's (MENTION_MENTION 1387, WORK_WORK 11 243). (2)
  The fields HP3 added (`refine`, `parents`, `refineLevel`, `pairsDeferred`) are omitted when
  empty ("Written-block identity" and "Counters" below), so the old policies' lines keep their
  bytes. (3) The HX3 policy comparison found only the
  `policy` field and the oversize sub-blocks different in the blocks.
- **Written-block identity.** A level-2 key can recur under two level-1 groups (one
  `title-token-year-v1` key under two token pairs of one title block) and a level-1 key under two
  original blocks (one token pair in two oversize title blocks), so a written block is identified by
  (kind, key, sub-block, `parents`): `parents` lists the oversize ancestors (the original key for a
  level-1 block or a residual chunk, the original and level-1 keys for a level-2 block or chunk;
  empty for a chunk under the original key, whose key job 4 did not write). `candidate-block-v1`
  lines without parents are unchanged (the field is omitted when empty), and job 5 appends
  `\u0002<parents>` to the sub-block field of its shuffle keys only when there are parents
  (`CandidateJobs.subKey`), so the existing keys keep their bytes.

**Loss accounting (per original block, `refined-block-v1` and the counters).** With `implied =
n(n-1)/2` of the original block:

- `pairsEmittedLevel1` (e1): pairs of level-1 groups written whole;
- `pairsEmittedLevel2` (e2): distinct pairs of level-2 groups written whole;
- `pairsEmittedChunk` (ec): pairs of chunk sub-blocks (without a level-1 key, residuals without a
  level-2 key, and oversize level-2 groups);
- `pairsNotEmittedLevel1` (n1): pairs whose members are in different level-1 groups (or one has no
  level-1 key and the other has);
- `pairsNotEmittedLevel2` (n2): pairs of an oversize level-1 group that no level-2 block or
  level-2 chunk emits (including pairs with a residual member, and pairs cut apart in an oversize
  level-2 group);
- `pairsNotEmittedChunk` (nc): pairs of the chunked groups without a level-1 key and of the
  residuals that fall in different chunks.

Identity (tested per line and in the counters): `implied = e1 + e2 + ec + n1 + n2 + nc`, and
`pairsEmitted + pairsNotEmitted = pairsImplied`. A pair that several level-2 blocks write (two
mentions sharing several coauthor keys) is counted **once**, in the block of its smallest shared
level-2 key (byte order) and only when it is written there; its other occurrences are counted in
`pairOccurrencesRepeated`. This is conservative: a pair cut apart in its smallest shared group but
written in a later one counts as not emitted (n2), with its occurrence as repeated. Work level-2
keys (one per work) and level-1 keys (one per member) never overlap. `pairOccurrences` = the pairs
the written blocks hold (what job 5 forms) = emitted + repeated.

**EMITTED is a lower bound, NOT_EMITTED an upper bound (human decision 3 of 2026-11-14).** For
level-2 pairs the counts are conservative by definition. A pair is attributed to one group only,
the group of its smallest shared level-2 key, so that a pair written by several level-2 groups is
not counted several times. When that group was oversize and cut the pair apart while a later group
of the same pair wrote it, the pair is in the job 5 occurrences (and becomes a `MatchCandidate`)
but is counted in `pairsNotEmittedLevel2` and its occurrence in `pairOccurrencesRepeated`. So
`PAIRS_EMITTED_LEVEL2` (and `pairsEmitted`) can be smaller, and `PAIRS_NOT_EMITTED_LEVEL2` (and
`pairsNotEmitted`) larger, than the true numbers of distinct pairs written and not written; the
identities above still hold exactly. Level 1, the chunks and job 4 count each pair in exactly one
place, so their counts are exact. Since HX3 the only multi-key level 2 is the mention coauthor key
(a work has one year companion), so the bounds can only differ for `MENTION_MENTION` level-2
pairs. The pairs actually written are all formed by job 5 and de-duplicated by `match-candidates`,
so no written pair is lost by this accounting; only its attribution is conservative.

**Counters.** `candidate-blocking` (`ScholarChain.Blocking`): `CANDIDATE_PAIRS_DEFERRED_TO_REFINEMENT`,
`MEMBERS_DEFERRED_TO_REFINEMENT`, `COAUTHOR_CONTEXTS`, `COAUTHOR_CONTEXT_BYTES` (HX3 item 5: the
UTF-8 bytes of the contexts' shuffle keys and values), `COAUTHOR_CONTEXTS_ATTACHED`,
`COAUTHOR_CONTEXTS_UNMATCHED`, `TITLE_TOKEN_SIZE_LINES`; identity `CANDIDATE_PAIRS_IMPLIED =
CANDIDATE_PAIRS_EMITTED + CANDIDATE_PAIRS_NOT_EMITTED_BY_POLICY +
CANDIDATE_PAIRS_DEFERRED_TO_REFINEMENT` (the deferred term is 0 under the other policies). The
`oversize-block-v1` line of a deferred block has `subBlocksWritten` 0, `pairsEmitted` 0,
`pairsNotEmitted` 0 and `pairsDeferred` = `pairsImplied` (`pairsDeferred` is omitted when 0, so the
other policies' lines are unchanged; also in `largest-block-v1`). `candidate-refine`
(`ScholarChain.Refine`): `ORIGINAL_BLOCKS`, `MEMBERS`, `MEMBERS_WITHOUT_LEVEL1_KEY`,
`MEMBERS_WITHOUT_LEVEL2_KEY`, `LEVEL1_GROUPS`, `LEVEL1_OVERSIZE_GROUPS`, `LEVEL2_GROUPS`,
`LEVEL2_OVERSIZE_GROUPS`, `BLOCKS_WRITTEN`, `PAIRS_IMPLIED` (= job 4's deferred pairs),
`PAIRS_EMITTED_LEVEL1`, `PAIRS_EMITTED_LEVEL2` (a lower bound), `PAIRS_EMITTED_CHUNK`,
`PAIRS_NOT_EMITTED_LEVEL1`, `PAIRS_NOT_EMITTED_LEVEL2` (an upper bound; both bounds: human
decision 3, "EMITTED is a lower bound …" above), `PAIRS_NOT_EMITTED_CHUNK`, `PAIR_OCCURRENCES`,
`PAIR_OCCURRENCES_REPEATED`, `DUPLICATE_ENTRIES` (HX3 item 2; also `ScholarChain`
`DUPLICATE_RECORDS`), `TOKEN_SIZES_LOADED` and `TOKEN_SIZE_CHARS` (HX3 item 5; both **per task,
summed**: every map task loads the whole token-size map and adds its own figures, so the job value
is the per-task figure times the number of map tasks and grows with the number of input splits;
review W2-NIT-2); the driver adds `LARGEST_LEVEL1_GROUP` and
`LARGEST_WRITTEN_BLOCK`. `ScholarChain.RefineKeyFunction`: emissions per refined function (a
member's level-2 keys are counted whether or not its level-1 group turns out oversize). Job 4 also
counts `MEMBER_BYTES` under every policy (HX3 item 5: the members' shuffle key and value bytes).
`ScholarChain` `EMITTED_PAIRS` = `PAIR_OCCURRENCES`. Job 5
reconciliation:
`candidate-pair-features` `PAIR_OCCURRENCES` = job 4 `CANDIDATE_PAIRS_EMITTED` + `candidate-refine`
`PAIR_OCCURRENCES` (tested).

**Reports and run report.** `reports/…/refined-blocks/` (`refined-block-v1`: `format`, `runId`,
`candidateKind`, `blockKey` (original), `blockSize`, `maxBlockSize`, `policy`, `level1Groups`, `level1Oversize`,
`level2Groups`, `level2Oversize`, `membersWithoutLevel1Key`, `membersWithoutLevel2Key`,
`blocksWritten`, `largestLevel1Group`, `largestLevel2Group`, `largestWrittenBlock`,
`pairsImplied`, `pairsEmitted`, `pairsNotEmitted`, the six per-level counts, `pairOccurrences`,
`pairOccurrencesRepeated`). `membersWithoutLevel1Key` counts the members of the original block
that have no level-1 key (chunked under the original key). `membersWithoutLevel2Key` counts only
the members of **oversize level-1 groups** that have no level-2 key (the residual chunked under the
level-1 key); members of level-1 groups written whole are never counted there, whatever their keys
(work order HX4, review R20 W4). So it can be 0 while `ScholarChain.RefineKeyFunction`
`title-token-year-v1` (which counts every member's level-2 keys, oversize group or not) is smaller
than the number of work members: the members without a year are then all outside oversize
level-1 groups. The driver streams it (`RefinedBlockReport.countAndTop`; at most 40 held, trimmed
to 10 on reaching 40) into `counters.json` `refinedBlockCount` (the total), `refinedBlocks` (the 10
largest original blocks, in `RefinedBlockReport.ordering`: size descending, then kind and block key
in byte order) and `refinedBlocksReport` (the report directory), derives the job counters
`LARGEST_LEVEL1_GROUP` and `LARGEST_WRITTEN_BLOCK` (the maxima over every report line), and the
summary prints one `refined blocks <n> (the <k> largest listed; all in <dir>)` line and one
`refined block …` line per listed block. Test: RefineSuite "HX5 (R21 M3-MINOR-1): the
refined-block outputs of counters.json, …" (on the shared refine run, and the cap and order on
1000 synthetic reports). Working outputs kept, each with
`_SUCCESS`: the directories `_work/hadoop/run=R/candidate-blocking/oversize-members/`,
`_work/hadoop/run=R/candidate-blocking/token-sizes/` and `_work/hadoop/run=R/candidate-refine/blocks/`,
listed in the `counters.json` `outputs` map under the keys `work/oversize-members`,
`work/title-token-sizes` and `work/refined-blocks` (keys of that map, not directory paths; review
V4-NIT-4).

**`MatchCandidate` effects.** Refined keys reach `MatchCandidate.blockKeys` (the union of the keys
of the written blocks that hold the pair). `candidateId` is unchanged (block keys are not an ID
input), and `hadoop-preliminary-features-v1` is unchanged: `blockKeyCount` already depends on the
policy (R9-MINOR-3), which the run manifest records. No score, confidence, threshold or decision.

**Determinism and bounds.** No task shares mutable state; every reduce call's order is the sort
order of the shuffle keys, which are unique per entry; the token-size map is read-only. A rerun of
`candidate-refine` on the same inputs gives byte-identical blocks and reports (tested). Reducer
memory: at most `max-block-size` + 1 entries in all buffers together (above), each with its
level-2 key list (at most `oversize-team-threshold` - 1 coauthor keys). Costs: under this policy
every mention with a key adds one coauthor context to the job 4 shuffle (works of 2 authors up to
`oversize-team-threshold`) and every map-output member carries its `refine` field; an oversize
member with k level-2 keys is shuffled k + 1 times by `candidate-refine`.

**Measured costs (HX3 item 5, reviews V1-MINOR-3 and V1-MINOR-4; acceptance sample run of HX3,
`LocalSampleRun`, 2 reduce tasks, `max-block-size` 50, threshold 100).**

| Figure | `refine-then-chunk-v1` | `chunk-sorted-v1` |
|---|---|---|
| job 4 map-output records (`TaskCounter.MAP_OUTPUT_RECORDS`) | 10 186 | 7 362 |
| job 4 member bytes (`MEMBER_BYTES`: UTF-8 key and value bytes of the block members) | 3 036 017 (with their `refine` fields) | 2 160 100 |
| job 4 coauthor contexts (`COAUTHOR_CONTEXTS`, `COAUTHOR_CONTEXT_BYTES`) | 2 824 records, 4 490 446 bytes | none |
| job 4 shuffle bytes, members plus contexts (rejects not counted: 0 here) | 7 526 463 | 2 160 100 |
| token-size map (`TITLE_TOKEN_SIZE_LINES`; per map task `TOKEN_SIZES_LOADED` / `TOKEN_SIZE_CHARS`, 2 map tasks) | 77 entries, 506 chars per task | not built |

So on the samples the policy multiplies job 4's shuffle bytes by about 3.5 (the `refine` fields
add 875 917 bytes, the contexts 4 490 446), and the contexts are 60 % of them. `MEMBER_BYTES` and
`COAUTHOR_CONTEXT_BYTES` are job counters rather than Hadoop's `MAP_OUTPUT_BYTES`, because the
latter includes the reject keys, which hold the input path, so it would differ between equal
inputs read from different files (a first HX3 attempt that reported `MAP_OUTPUT_BYTES` failed the
gzip-equivalence tests of `PipelineSuite` and `SourcePipelineSuite`). **Bound.** A work of `n` authors (2 <= `n` <= `oversize-team-threshold`) adds `n`
contexts with `n - 1` coauthor keys each, so the contexts hold `n(n - 1)` keys: twice the
`n(n - 1)/2` pair candidates job 6 already writes for that team, never more than
`threshold x (threshold - 1)` keys per work, and nothing for an oversize team. Their volume is
therefore bounded by twice job 6's pair output for the non-oversize teams (job 6 wrote 544 278
pairs here, giant team included). **Not restricted:** only members of oversize mention blocks use
the contexts, but which blocks are oversize is known only in the job 4 reducer, after the shuffle;
restricting them needs one more pass (or a join with job 4's block sizes), which is not cheap. A
constant-factor cut (sending only the coauthor's surname-initial value and rebuilding the key in
the reducer) is possible and deterministic; it is left as a follow-up because it does not change
the bound. The token-size map holds one entry per distinct title token of 2 or more works of the
run (`TITLE_TOKEN_SIZE_LINES`); every map task of `candidate-refine` loads all of it. Restricting it
to the tokens of oversize members would need those tokens before the job starts (one more pass),
so it is not restricted either. **Full-scale risk:** on the full DBLP (millions of titles) the map
can reach the order of 10^6 entries, about 100 MB of Java heap per map task, and the contexts can
reach the size of job 6's pair output for teams under the threshold; both need a measurement on
EMR before a full run (an infra-engineer smoke run with human approval).

**Residual risks.** The token-size map grows with the number of title tokens of 2 or more works
(mapper memory, not reducer memory; measured above on the samples only). The level-2
mention key needs a coauthor whose name gives a key; a common name with unique coauthors per
paper (the common-name fixture at `max-block-size` 40) refines into singleton level-2 groups and
emits nothing more at level 2 (counted). The `name-given-surname-v1` split re-implements core's
private name split for a Hadoop-only key, guarded by the equality with core's
`name-surname-initial-v1` key; a core change of that split would turn the guard into missing
level-1 keys (members chunked, counted), never into wrong blocks.

**Tests** (`RefineSuite`): each key function ("HP3 keys: …": Unicode, comma order, DBLP suffix,
non-Latin script, missing given names; one coauthor key per coauthor; missing year and the prefix
form; the token pair by global size with ties, Unicode byte order, single-token and empty
titles); coauthor contexts folded and orphans counted; job 4 at max (written whole), max + 1
(deferred) and 100 003 members (at most max + 1 held); the refinement core at max (level 1
written whole), max + 1 (level-2 refinement with a pair shared by two coauthor keys counted once,
a residual), very large (10 001 members chunked under the original key; an oversize level-2 group
chunked; a partial case), and the conservative count; a local-runner pipeline over the Phase 4
fixtures (without the giant-team and ORCID fixtures, which take no part in blocking; test
runtime) with `max-block-size` 50 and 2 reduce tasks: the common-name block
`name-surname-initial-v1:placeholder a` and `title-token-v1:synthetic` refine, every identity
holds per line and in the counters, job 4 and `candidate-refine` agree, refined blocks are valid,
bounded and unique, job 5 reconciles, refined keys reach `MatchCandidate.blockKeys`; a rerun of
`candidate-refine` is byte-identical, a rerun at `max-block-size` 40 takes the 50-member
level-1 group `name-given-surname-v1:alex placeholder` through level 2 (`name-coauthor-v1`; its
unique coauthors per paper give level-2 loss, counted, with every identity holding), and the job is
skipped under another policy. `BlockingSuite`
"job 4 policy: names; an unknown name is rejected" lists the three names. Work order HX3 adds:
"HX3 keys (decision 2): work level 1 is the year-free title-token-pair-v1; level 2 the year key"
(replacing HP3's year-first key test), "HX3 item 2: one member twice in one level-2 group is
merged; no self-pair is written" (it reproduces the self-pair of the HP3 code: a member whose
coauthor keys repeat one key, max 2; and the `candidate-pair-features` guard), "HX3 item 3
(V1-MINOR-1): all buffers together hold at most max + 1 entries" (fails on the HP3 code, which
held 2 x max), "HX3 item 9 (V1-NIT-2): one oversize-team rule …" and "HX3 item 7: retention of
the HP3 _work directories …"; the pipeline test now asserts that `title-token-pair-v1` blocks are
written.

**Oversize-team rule (review V1-NIT-2).** Job 4 attaches coauthor contexts only for works that are
not oversize teams, with the rule `mention-teams` uses to flag one (`Teams.isOversize`: more
authors than `oversize-team-threshold`), so a team of exactly the threshold gets contexts and is
not flagged, and one more author does the opposite. Both read the author list of one source work
(job 4 from the work record, `mention-teams` from the team built from it, whose `authorCount` is
that list's size).

## Job 5: candidate feature construction (README Phase 4 job 5; work order PD2)

README job 5: "Join records within blocks. Compute deterministic match features. Emit
MatchCandidate records rather than final guesses hidden inside logs." Three MapReduce jobs, run
after `candidate-blocking` and skipped when it was skipped. They write deterministic
**preliminary** features only: no score, confidence, threshold or decision (P4-2); entity
resolution (Phase 5) reads the candidates.

### Inputs and the join

- **Inputs** (all of this run, listed by the driver with a role; the mapper fails setup on an
  unlisted file): job 4's blocks (`_work/…/candidate-blocking/blocks/`, `candidate-block-v1`,
  role `blocks`) and, under `refine-then-chunk-v1`, `candidate-refine`'s blocks
  (`_work/…/candidate-refine/blocks/`, same format and role; their `parents` extend the sub-block
  field of the shuffle keys, `CandidateJobs.subKey`, so equal refined keys under different parents
  stay different blocks); the curated `author-mentions` and `works` of every source and snapshot (roles
  `mentions`, `works`); the curated `mention-authorships` (role `authorships`, the source of a
  mention's year; DBLP only before work order HP2, every source since). Teams are not read: no
  feature of this version needs them.
- **`candidate-member-join` (reduce-side join keyed by entity).** Map: each curated record
  becomes a **profile part** (`feature-profile-v1`: the entity ID and only the fields the features
  read, no provenance), key `E\t<entity ID>\t0<part tag><sha-256 of the part>`, part tag `A`
  (authorship: work ID, year), `M` (mention: work ID, normalized name, ORCID) or `W` (work: work
  ID, normalized title, DOI, year); each member of each block line becomes a **block reference**,
  key `E\t<entity ID>\t1<kind>\u0001<block key>\u0001<10-digit sub-block>` (unique per entity).
  Secondary sort (`GroupPrefixPartitioner`, `GroupPrefixComparator`, as job 4): one reduce call is
  one entity, its profile parts first (by tag, then digest), then its block references. The
  reducer holds at most one part per tag (three), never the references: each reference is written
  at once with the entity's merged profile (`candidate-member-v1`). Identical parts (the same
  record in two snapshots) are duplicates (`DUPLICATE_RECORDS`); two different parts of one tag
  are a **profile conflict**: that tag's fields are left out for the entity (its features are
  omitted and counted), never guessed. A reference with no part at all (a block member without a
  curated record of this run; not expected) keeps no profile and is counted
  (`MEMBERS_WITHOUT_RECORD`); a reference whose entity had parts but every one of them conflicted
  also keeps no profile and is counted once, as `MEMBERS_ALL_PARTS_CONFLICTED`, never as
  `MEMBERS_WITHOUT_RECORD` (review R9-NIT-1; its conflicts are in `PROFILE_CONFLICTS`). In both
  cases the pairs keep only the features that need no record.
- **`candidate-pair-features` (pairs within blocks).** Map: each `candidate-member-v1` line, key
  `S\t<kind>\t<block key>\t<sub-block field>\t<entity ID>` (the sub-block field is the 10-digit
  sub-block, followed by `\u0002<parents>` for a `candidate-refine` block). Grouped by the key
  without the entity ID, so one reduce call is one written (sub-)block with its members sorted by
  ID; the reducer holds at most `max-block-size` members (the bound job 4 and `candidate-refine`
  enforce; a larger group fails the task), merges a second copy of one entity into the first
  (`DUPLICATE_MEMBERS_MERGED`, HX3 item 2: no pair with `left == right` is ever formed; 0 on
  pipeline output, asserted on the shared `chunk-sorted-v1` run (MatchCandidateSuite "job 5
  pipeline: counters reconcile …") and the `refine-then-chunk-v1` run (RefineSuite "HP3 pipeline:
  refined blocks are valid …"); the call site is exercised by a crafted duplicate member,
  MatchCandidateSuite "R9-MINOR-1: candidate-pair-features: … HX4 item 1 …", work order HX4) and
  writes one **pair occurrence** (`candidate-pair-v1`) per unordered pair,
  (left, right) in canonical order (CONTRACTS.md §4, byte order of the IDs), with its `mc1:`
  candidate ID (`StableIds.matchCandidate`), its block key and its features. So the occurrences
  equal job 4's `CANDIDATE_PAIRS_EMITTED` plus, under `refine-then-chunk-v1`, `candidate-refine`'s
  `PAIR_OCCURRENCES` (both counted per written block, before de-duplication; review V4-MINOR-1).
- **`match-candidates` (de-duplication across blocks).** Map: each occurrence, key
  `C\t<candidate ID>\t<block key>`; grouped by `C\t<candidate ID>`, so one reduce call is one
  (kind, left, right, feature-set version) with its block keys in byte order. The reducer streams
  them, keeps the sorted, distinct union of block keys and the location of every occurrence (its
  input URI, offset and whole working line, held for the reject path), and writes **one
  `MatchCandidate`** with `blockKeys` = that union. **Memory bound (review R9-NIT-4):** a reduce
  call holds one occurrence line per written block that emitted the pair, so it is bounded by the
  number of written blocks the two entities share, which follows from the data, not from a
  configuration value such as `max-block-size`. Under `chunk-sorted-v1` and `skip-oversize-v1`
  that is at most the number of core block keys they share (one for a mention; for a work, at
  most its title-prefix key plus its distinct title words of the minimum length). Under
  `refine-then-chunk-v1` (HP3; review V4-MINOR-2) a refined key is written once per oversize
  ancestor (`parents`), so one key can occur in several written blocks. Per oversize original
  block the pair shares, it lands in at most one refined block, except a mention pair whose
  level-1 group is oversize: one level-2 block per coauthor key the two share. So the bound is
  the number of shared core keys of written blocks, plus one per shared oversize original block,
  plus, for mentions, the shared coauthor keys (at most `oversize-team-threshold` - 1 per shared
  oversize block). A pair of works with very long, identical titles is still the worst case. The
  features
  of every occurrence are equal by construction (they depend only on the two entities); a
  difference fails the task. Partitioning by the candidate ID gives part files sorted by
  `candidateId`, a key never spanning two files (CONTRACTS.md §6.1).

### Candidate kinds

`MENTION_MENTION` (two `am1:` mentions of one `name-surname-initial-v1` block) and `WORK_WORK`
(two `sw1:` source works of one title block). `MENTION_PERSON_RECORD` is **deferred**: no DBLP
person record is a curated output of this stage (X2), and this package adds no record type.

### Feature set `hadoop-preliminary-features-v1` (Hadoop-owned, CONTRACTS.md §5.3)

Every value is finite. A feature that cannot be computed is **omitted** (never NaN or infinite),
counted per kind and name in `ScholarChain.FeatureOmitted`; `sameSource` and `blockKeyCount` are
always present, so the map is never empty. Names avoid the reserved decision words (CONTRACTS.md
§7.1). Text comparisons use the core-normalized fields as written by the curated records
(`normalizedName`, `name-norm-v1`; `normalizedTitle`, `title-norm-v1`; `doi`, core DOI form); the
only operation applied here is splitting them at the single space that core normalization leaves
between words, so no shared normalization is redefined. No feature is a weighted sum, threshold or
decision.

| Feature | Kinds | Definition | Range | Missing input |
|---|---|---|---|---|
| `sameSource` | both | 1 when both sides come from the same dataset source (block member `source`), else 0 | {0, 1} | never missing |
| `blockKeyCount` | both | number of distinct keys of the **written** blocks (sub-blocks included) that emitted the pair; not every key the two entities share: an oversize block's key counts only when the pair landed in one written sub-block (`chunk-sorted-v1`) and never under `skip-oversize-v1`; under `refine-then-chunk-v1` the refined keys of the written refined blocks count instead (a refined key written under two parents, for example one `title-token-pair-v1` key in two oversize title blocks, counts once, because the count is over distinct keys, not over written blocks; HX3, review V4-MINOR-2). So the value depends on `max-block-size` and the oversize-block policy, which are run parameters recorded in the run manifest, not inputs of the feature-set version or the `mc1:` ID (review R9-MINOR-3) | integer >= 1 | never missing |
| `normalizedNameEqual` | `MENTION_MENTION` | 1 when the two `normalizedName` are equal, else 0 | {0, 1} | omitted without both names |
| `nameTokenJaccard` | `MENTION_MENTION` | \|A ∩ B\| / \|A ∪ B\| of the sets of space-separated words of the two `normalizedName` | [0, 1] | omitted without both names |
| `orcidEqual` | `MENTION_MENTION` | 1 when both ORCIDs (as asserted by the source) are equal, else 0 | {0, 1} | omitted unless both have an ORCID |
| `sameWorkId` | `MENTION_MENTION` | 1 when both mentions are on records of the same work ID (`w1:`/`wf1:`), else 0 | {0, 1} | omitted without both work IDs |
| `yearDistance` | both | \|year A − year B\| (mention year from its `MentionAuthorship`; work year from the work) | integer 0..8999 | omitted unless both years are known (since work order HP2 OpenAlex and Crossref mentions have authorship records too, so it is omitted only when a work has no year) |
| `normalizedTitleEqual` | `WORK_WORK` | 1 when the two `normalizedTitle` are equal, else 0 | {0, 1} | omitted without both titles |
| `titleTokenJaccard` | `WORK_WORK` | Jaccard of the space-separated words of the two `normalizedTitle` | [0, 1] | omitted without both titles |
| `workIdEqual` | `WORK_WORK` | 1 when both records carry the same work ID (for example one DOI read from DBLP and Crossref), else 0 | {0, 1} | omitted without both work IDs |
| `doiEqual` | `WORK_WORK` | 1 when both DOIs are equal, else 0 | {0, 1} | omitted unless both have a DOI |

A new or changed definition is a new feature-set version (it is an input of the `mc1:` ID).

### Output, rejects, reports

- **Curated:** `CuratedLayout.derived(root, "match-candidates", runId)`
  (`{root}/curated/match-candidates/source=scholarchain/snapshot=run-<uuid>/run=run-<uuid>/`),
  gzip JSON Lines sorted by `candidateId`, `_SUCCESS` last. Every record is validated with the
  core `MatchCandidate` validator (including the decision-word rule) before it is written; an
  invalid one is rejected (`SCHEMA_FAILURE`, one reject per occurrence, at the occurrence's
  working file and line). Provenance: `SCHOLARCHAIN`, snapshot `run-<uuid>`, `sourceRecordIds` =
  the two compared IDs, `upstreamSnapshots` = the dataset snapshots of both members (core
  `PairConsolidation.mergeProvenance` order), `policyVersion` null (the feature-set version is the
  record's own field).
- **Working output (kept, hadoop-owned, not data):** `_work/…/candidate-member-join/members/`
  (`candidate-member-v1`) and `_work/…/candidate-pair-features/pairs/` (`candidate-pair-v1`);
  the driver creates `_SUCCESS` in each after the jobs succeeded (as for job 4's `blocks/`).
- **Rejects:** `{root}/rejects/<job>/run=R/` for each of the three jobs (`reject-v1`): a line that
  does not parse or validate as its role's record (`SCHEMA_FAILURE`).
- **Key-value contracts and partitions:** above; every job uses the group-prefix partitioner
  (FNV-1a 32-bit of the group bytes modulo `reduceTasksFor(<job>)`), map-output compression
  `DefaultCodec`, gzip output, speculative execution off.

### Counters

- `ScholarChain` (all three): `INPUT_RECORDS` = `ACCEPTED_RECORDS` + map-side rejects;
  `REJECTED_RECORDS`, `SCHEMA_FAILURE`; `DUPLICATE_RECORDS` (join: identical profile parts;
  `match-candidates`: occurrences merged into an earlier one of the same candidate).
  `MISSING_KEY` keeps its meaning (rejects of records without a key) and is 0 here: every curated
  record has its key, and a block member without a record is counted as
  `MEMBERS_WITHOUT_RECORD` instead.
- **README-named standard counters (review R9-MINOR-2), incremented from the real values:**

  | Job | `CONFLICT_RECORDS` | `EMITTED_PAIRS` |
  |---|---|---|
  | `candidate-blocking` (job 4) | 0: job 4 has no conflict path (copies of one entity in one block are merged, `DUPLICATE_RECORDS`) | pairs written inside blocks, = `ScholarChain.Blocking` / `CANDIDATE_PAIRS_EMITTED` |
  | `candidate-member-join` | profile conflicts, = `PROFILE_CONFLICTS` (one per entity and part tag; the conflicting records are not rejected, their fields are left out) | 0: no pair is written |
  | `candidate-pair-features` | 0: no conflict path | pair occurrences written, = `ScholarChain.CandidatePairs` / `PAIR_OCCURRENCES` |
  | `match-candidates` | 0: occurrences of one candidate that differ fail the task rather than being counted | candidates written (one per de-duplicated pair), = `ScholarChain.MatchCandidates` / `CANDIDATES_WRITTEN` |

  `BlockingSuite` "R9-MINOR-2: …" and `MatchCandidateSuite` "job 5 pipeline: counters reconcile
  …" and "R9-MINOR-1: … candidate-member-join …" pin each value.
- `ScholarChain.CandidateJoin`: `BLOCK_LINES`, `BLOCK_REFERENCES`, `PROFILE_PARTS`,
  `MEMBERS_JOINED` (= `BLOCK_REFERENCES`), `MEMBERS_WITHOUT_RECORD` (references whose entity had
  no profile part), `MEMBERS_ALL_PARTS_CONFLICTED` (references whose entity had parts, all
  conflicting; R9-NIT-1), `PROFILE_CONFLICTS`, `RECORDS_WITHOUT_BLOCK` (records that are in no
  written block, for example singleton blocks).
- `ScholarChain.CandidatePairs`: `SUB_BLOCKS`, `MEMBERS`, `PAIR_OCCURRENCES` (= job 4
  `CANDIDATE_PAIRS_EMITTED` + `candidate-refine` `PAIR_OCCURRENCES`, the second term 0 under the
  other policies; review V4-MINOR-1), `DUPLICATE_MEMBERS_MERGED` (HX3 item 2, the self-pair guard;
  written only when not 0).
- `ScholarChain.MatchCandidates`: `PAIR_OCCURRENCES` (read), `CANDIDATES_WRITTEN`,
  `CANDIDATES_MENTION_MENTION`, `CANDIDATES_WORK_WORK`, `DUPLICATE_PAIRS_MERGED`,
  `CANDIDATES_REJECTED`, `OCCURRENCES_REJECTED`. Identity: `PAIR_OCCURRENCES` =
  `CANDIDATES_WRITTEN` + `DUPLICATE_PAIRS_MERGED` + `OCCURRENCES_REJECTED`.
- `ScholarChain.FeatureOmitted`: `<kind>.<feature>` per written candidate that lacks the feature.
- The run's candidates per kind are in `PipelineResult.matchCandidates` and the summary.

### Determinism and tests

No task shares mutable state; every reduce call's order is the sort order of unique keys, so two
runs of one input and run ID give byte-identical candidate files (tested). Tests
(`MatchCandidateSuite`): each feature (missing inputs, Unicode, bounds), the decision-word rule
over the vocabulary, candidate ID stability (one pair from two blocks gives one record with both
keys), every written record passes the core validator, and a local-runner pipeline over the Phase
4 fixtures (common name, giant team, OpenAlex, Crossref) asserting counts, the reconciliation with
job 4 and byte-identical reruns. That pipeline run is shared with `BlockingSuite` (`SharedRuns`,
review R9-MINOR-4: one run in the test JVM instead of two), and the tests' local runner
(`TestSupport.localConf`, also used by `LocalSampleRun`) runs up to 4 map and 4 reduce tasks at a
time with a 16 MB sort buffer; output files are per partition and do not depend on task scheduling
(the byte-identical rerun tests hold). Failure and edge paths (review
R9-MINOR-1), each job run on crafted inputs built from that run's records:
"R9-MINOR-1: candidate-member-join: …" (a map-side `SCHEMA_FAILURE` for each input role, a profile
conflict, an entity whose parts all conflict, a member without record, a record without block, and
the standard `CONFLICT_RECORDS`), "R9-MINOR-1: candidate-pair-features: …" (map-side
`SCHEMA_FAILURE`, rejects in line-offset order, features of members without a profile) and
"R9-MINOR-1: match-candidates: …" (map-side `SCHEMA_FAILURE`; a candidate refused by the core
validator, a decision-word feature name, has each of its two occurrences rejected and is not
written; the occurrence identity holds).

### Residual risks

Features cover only what the curated records carry (no coauthor, venue or affiliation features in
this version); the candidates inherit job 4's
oversize-block loss; a hot entity (a work in many title-token blocks) costs its join reducer I/O,
not memory.

## README job 7: graph export preparation (work order HP3 item 5)

README job 7: "Emit partitioned work, author-mention, team, pair-candidate, topic, institution, and
other selected enrichment files for Spark." No separate job writes them: the curated outputs of
jobs 1 to 6 already are these files, partitioned Hive-style by `source=`, `snapshot=` and `run=`
(core `CuratedLayout`, CONTRACTS.md §6.1, §6.2), gzip JSON Lines `part-r-NNNNN.jsonl.gz`, each
directory complete when its `_SUCCESS` exists, every record carrying its provenance. Spark
(Phase 6) reads them from the curated zone and never re-parses raw data (CLAUDE.md, "Architecture
invariants"). The check confirmed that every category README job 7 names exists; no job was added.
Paths below are relative to `{root}/curated/`; `S` is the dataset snapshot label, `R` the run label
`run-<uuid>`; "derived" directories use `source=scholarchain/snapshot=R/run=R/`.

| README category | Record type (core) | Directory | Written by (internal job) | Sources | Partition columns |
|---|---|---|---|---|---|
| work | `WorkRecord` | `works/source=<src>/snapshot=S/run=R/` | `dblp-extract` (DBLP), `source-normalize` (OpenAlex, Crossref) | dblp, openalex, crossref | `source`, `snapshot`, `run` |
| author-mention | `AuthorMention` | `author-mentions/source=<src>/snapshot=S/run=R/` | `mention-teams` (DBLP), `source-rekey` (OpenAlex, Crossref) | dblp, openalex, crossref | `source`, `snapshot`, `run` |
| team | `MentionTeam` | `mention-teams/source=scholarchain/snapshot=R/run=R/` | `mention-teams` | derived from every source's works (`source` field in the record) | `source`, `snapshot`, `run` |
| pair-candidate | `MentionPairCandidate` | `mention-pair-candidates/source=scholarchain/snapshot=R/run=R/` | `mention-pairs` | derived, every source | `source`, `snapshot`, `run` |
| (author-paper, README job 6) | `MentionAuthorship` | `mention-authorships/source=scholarchain/snapshot=R/run=R/` | `mention-pairs` | derived, every source | `source`, `snapshot`, `run` |
| topic | `Topic` | `topics/source=<src>/snapshot=S/run=R/` | `source-rekey` | openalex (the Crossref directory exists with `_SUCCESS` and no record: the Crossref mapping emits no `Topic`) | `source`, `snapshot`, `run` |
| topic link (enrichment) | `SourceWorkTopic` | `work-topics/source=<src>/snapshot=S/run=R/` | `source-rekey` (HP2) | openalex, crossref | `source`, `snapshot`, `run` |
| institution | `Institution` | `institutions/source=<src>/snapshot=S/run=R/` | `source-rekey` | openalex (Crossref directory empty, as for topics; Crossref affiliation names are in `source-mention-attributes`) | `source`, `snapshot`, `run` |
| venue (enrichment) | `Venue` | `venues/source=<src>/snapshot=S/run=R/` | `source-rekey` | openalex (Crossref directory empty) | `source`, `snapshot`, `run` |
| work attributes (enrichment) | `SourceWorkAttributes` | `source-work-attributes/source=<src>/snapshot=S/run=R/` | `mention-teams` (DBLP), `source-rekey` (OpenAlex, Crossref) | dblp, openalex, crossref | `source`, `snapshot`, `run` |
| mention attributes (enrichment) | `SourceMentionAttributes` | `source-mention-attributes/source=<src>/snapshot=S/run=R/` | `source-rekey` (HP2) | openalex, crossref | `source`, `snapshot`, `run` |
| exact identifiers (enrichment) | `ExactIdentifierOccurrence` | `exact-identifiers/source=<src>/snapshot=S/run=R/` | `exact-identifiers` | every (source, snapshot) input of the run, whenever the job runs: a directory with `_SUCCESS` is promoted for each, empty when that input has no identifier | `source`, `snapshot`, `run` |
| person records (enrichment) | `PersonRecord` | `person-records/source=orcid/snapshot=S/run=R/` | `orcid-normalize` | orcid | `source`, `snapshot`, `run` |
| candidates (input of Phase 5, not of Spark directly) | `MatchCandidate` | `match-candidates/source=scholarchain/snapshot=R/run=R/` | `match-candidates` | derived | `source`, `snapshot`, `run` |

`unsupported-identifiers/…` (every source) is also curated; it is an audit record, not graph input.
Working outputs under `_work/` (blocks, refined blocks, joined members, pair occurrences, occurrence
lines, oversize members, title-token sizes) are not curated data and are not Spark inputs. Every
curated directory in the table above, and every rejects directory, is listed in the run report's
`outputs` map (`counters.json`), the place Spark's input listing reads. So are the kept working
directories (`work/…` keys) and the report directories, with one exception: `reports/team-stats/`
has no `outputs` entry; of its content only the largest team and the summed `teams` count reach
`counters.json`, as `largestTeam` (review R22 F5-NIT-2). The run manifest (`run-manifests/…`,
CuratedLayout `runManifest`, below in "Paths, idempotency, compression, determinism") is not in
`outputs` either, and `counters.json` has no field for it: its path reaches only
`PipelineResult.manifestPath` and the driver's printed summary (the `manifest <path>` line of
`PipelineSummary`). It records the run's inputs and policy versions (work order HX5, R21
M4-MINOR-1, M4-NIT-2; wording corrected in work order HX7, review R22 F5-MINOR-1).

**Grammar of the `outputs` keys (work order HX5, R21 M4-MINOR-2; the keys are unchanged).** `rt`
is a core `RecordTypes` name, `src` a source manifest key (`dblp`, `openalex`, `crossref`,
`orcid`), `S` a snapshot label (it contains no `/`), `job` an internal job name:

| Key form | Used for |
|---|---|
| `<rt>/<S>` (two segments) | DBLP per-source curated outputs of `dblp-extract` and `mention-teams`: `works`, `unsupported-identifiers`, `author-mentions`, `source-work-attributes` |
| `<rt>/<src>/<S>` (three segments) | per-source curated outputs of `source-normalize`, `source-rekey` and `orcid-normalize` (OpenAlex, Crossref, ORCID), and `exact-identifiers/<src>/<S>` for every source including DBLP |
| `<rt>` (one segment) | derived curated outputs: `mention-teams`, `mention-authorships`, `mention-pair-candidates`, `match-candidates` |
| `rejects/<job>` | the rejects directory of each job that ran |
| `reports/<name>` | report directories under `{root}/reports/hadoop/run=R/` (all but `team-stats`, above) |
| `work/<name>` | kept working directories under `_work/` (`candidate-blocks`, `oversize-members`, `title-token-sizes`, `refined-blocks`, `candidate-members`, `candidate-pairs`) |
| `work/occurrences/<job>/<src>/<S>` | the kept occurrence lines of `dblp-extract`, `source-normalize` and `orcid-normalize` (input of `exact-identifiers`) |

A reader tells the forms apart by the first segment (`rejects`, `reports`, `work`) and, for a
record type, by the number of segments: two means DBLP, three names the source. No two keys
collide.
Gaps found:
none for the named categories (the team, pair and authorship files are derived records partitioned
by the run, not by dataset snapshot; their per-source origin is the `source` field and the
provenance's `upstreamSnapshots`).

## Paths, idempotency, compression, determinism

- Curated output: `CuratedLayout`; run manifest: `CuratedLayout.runManifest`, one canonical line,
  created with overwrite disabled before the first job (stage `hadoop-ingest`, inputs = every file
  read with its source and snapshot, parameters = the §8.1 values used, policy versions listed).
- **Root and input URIs (review R3-NIT-1).** The output root and every input are URIs: a space is
  written `%20`, a percent sign `%25` (for example `file:///tmp/a%20b`). The pipeline turns every
  URI string into a Hadoop `Path` with `JobSupport.path` (`new Path(new URI(s))`), never with
  `new Path(String)`, which would encode the `%` a second time. Test: `RunLayoutSuite` "R3-NIT-1: a
  root and an input path with a space and a percent sign work end to end" (same work and pair counts
  as a plain root; files under the literal directory names; no `%2520` directory). **Glob
  characters** (`* ? [ ] { }`) in an input path are **not supported** (`FileInputFormat` expands
  them); this is documented, not tested.
- Rejects `{root}/rejects/{job}/run=R/`; reports `{root}/reports/hadoop/run=R/` (`counters.json`,
  `field-diagnostics/`, `oversize-teams/`, `team-stats/`, `team-stats-by-source/` (HP2),
  `source-field-diagnostics/`, `oversize-blocks/`, `largest-blocks/`, `refined-blocks/` (HP3),
  `exact-identifier-groups/`, `exact-identifier-conflicts/`); job working output
  `{root}/_work/hadoop/run=R/{job}/` (including the kept occurrence lines of `dblp-extract`,
  `source-normalize` and `orcid-normalize`, and under `refine-then-chunk-v1` the kept
  `candidate-blocking/oversize-members/`, `candidate-blocking/token-sizes/` and
  `candidate-refine/blocks/`). See "Hadoop-owned directories" below.
- A run never overwrites output: a second run with the same run ID and root fails on the
  manifest; every destination must be empty. What a run moves or removes is listed exactly under
  "Retention and cleanup" below.
- Map output: `DefaultCodec`. Final output: gzip, one stream per file, written with
  `java.util.zip.GZIPOutputStream` (no time or name in the header). Speculative execution is off.
- Determinism: shuffle sort and stable partitions fix line order; reducers sort their values before
  deciding; no task shares mutable state with another; the start time is injected. Two runs of one
  input give equal output after replacing the run ID; the same input and run ID give byte-identical
  files (tested).

## Hadoop-owned directories: `rejects/`, `reports/`, `_work/` (G2-5(a))

These three directories sit beside `curated/` under the same `{root}`. They are owned and defined
by hadoop-engineer (this file), not by a `core` contract.

| Directory | Holds | Format |
|---|---|---|
| `{root}/rejects/{job}/run=R/` | every record a job refused, with its reason, input file, locator and a bounded excerpt | `reject-v1` gzip JSON Lines, `_SUCCESS` last |
| `{root}/reports/hadoop/run=R/` | run evidence: `counters.json` (`hadoop-run-report-v1`; since PD1 also `largestBlocks` and `oversizeBlocks`, additive), `field-diagnostics/` (`field-diagnostic-v1`), `oversize-teams/` (`oversize-team-v1`), `team-stats/` (`team-stats-v1`), `team-stats-by-source/` (`source-team-stats-v1`, HP2; `counters.json` also gains `largestTeamBySource`, additive), `source-field-diagnostics/`, `oversize-blocks/` (`oversize-block-v1`; since HP3 `pairsDeferred`, additive), `largest-blocks/` (`largest-block-v1`), `refined-blocks/` (`refined-block-v1`, HP3; `counters.json` also gains `refinedBlockCount`, `refinedBlocks` and `refinedBlocksReport`, additive), `exact-identifier-groups/` and `exact-identifier-conflicts/` (`exact-identifier-group-v1`, HP1) | hadoop-owned report formats; gzip JSON Lines with `_SUCCESS`, except the single `counters.json` |
| `{root}/_work/hadoop/run=R/{job}/` | each job's raw MapReduce output before the driver moves its part files into the destinations above and into `curated/`; after a successful run it holds only empty directories, each job's own Hadoop `_SUCCESS` file, job 1's `source-work-attributes` working part files (job 2's input, kept), `source-normalize/rekey/…` (kept), `candidate-blocking/blocks/` (`candidate-block-v1`, README job 4's working output, the input of README job 5, kept), under `refine-then-chunk-v1` (HP3) `candidate-blocking/oversize-members/` (`oversize-member-v1`) and `candidate-blocking/token-sizes/` (`title-token-size-v1`) (the input of `candidate-refine`, kept) and `candidate-refine/blocks/` (`candidate-block-v1` with `parents` and `refineLevel`, an input of README job 5, kept), each with a driver-written `_SUCCESS`, `candidate-member-join/members/` (`candidate-member-v1`) and `candidate-pair-features/pairs/` (`candidate-pair-v1`) (README job 5's working output, kept), `{dblp-extract,source-normalize,orcid-normalize}/occurrences/source=<k>/snapshot=<S>/` (`ExactIdentifierOccurrence` lines, README job 3's input, kept with a driver-written `_SUCCESS`; HP1), and the hidden `.crc` checksum files of the local file system; never a `_temporary/` directory | Hadoop job output; not data |

How they differ from curated outputs:

- **Not inputs to Spark or to any later stage.** Phase 6 reads only `curated/` (CLAUDE.md:
  "Hadoop MapReduce output (curated zone) is the only input to the Spark graph stage"). No stage
  reads `rejects/`, `reports/` or `_work/` as data.
- **No `core` contract.** Their formats are versioned here (`reject-v1`, `field-diagnostic-v1`,
  `hadoop-run-report-v1`, `oversize-team-v1`, `team-stats-v1`, `source-team-stats-v1`,
  `oversize-block-v1`, `largest-block-v1`, `exact-identifier-group-v1`, `candidate-block-v1`,
  `candidate-member-v1`, `candidate-pair-v1`, and since HP3 `refined-block-v1`,
  `oversize-member-v1` and `title-token-size-v1`) and may change with a new version label in this
  file, without a `CONTRACTS.md` change. They are not validated by `core`.
- They follow the run-scoped layout (`run=run-<uuid>`) and the never-overwrite rule of curated
  output, but not `CuratedLayout` (no `source=` or `snapshot=` segment at the top level).

Retention and cleanup:

- **What a run moves or removes (human decision Option A, 2026-11-09).** Exactly two things, both
  approved:
  1. **Output promotion.** After a job succeeded, `HadoopPipeline.promote` moves (file system
     `rename`) each completed `part-r-NNNNN.jsonl.gz` file from that job's `_work/` output into
     its destination under `curated/`, `rejects/` or `reports/`, then creates `_SUCCESS` there. The
     destination must be empty or absent; a non-empty destination fails the run, so nothing is
     overwritten. Job 1's attribute working files are not promoted (job 2 reads them and writes
     the curated attributes) and stay in `_work/`; likewise `candidate-blocking/blocks/` (README
     job 4) stays in `_work/` as the input of PD2, and under `refine-then-chunk-v1` (HP3)
     `candidate-blocking/oversize-members/`, `candidate-blocking/token-sizes/` (the input of
     `candidate-refine`) and `candidate-refine/blocks/` (an input of PD2) stay in `_work/`, each
     with a driver-written `_SUCCESS`; the `refined-blocks/` report and `candidate-refine`'s
     rejects are promoted like every other report and reject.
  2. **Hadoop's own `_temporary/` scratch.** Hadoop's `FileOutputCommitter` commits task output
     from `<job output>/_temporary/` into the job's `_work/` directory and removes `_temporary/`
     when the job commits. The pipeline itself deletes nothing.
- **Nothing else is deleted or overwritten automatically**: no completed output in `curated/`, no
  retained evidence, no reject or report, and no other remaining `_work/` contents (including job
  1's attribute working files and the `_SUCCESS` files Hadoop writes there). Outside `{root}`,
  the local runner and YARN also clean their job-submission staging and task-local directories
  (`mapreduce.jobtracker.staging.root.dir`, `mapreduce.cluster.local.dir`); these are framework
  scratch, never under `curated/`, `rejects/`, `reports/` or `_work/`.
- Test: `RunLayoutSuite` "retention (item 8): a finished run leaves promoted parts, _SUCCESS, and
  the documented _work" runs the local pipeline and asserts this layout: every destination holds
  only part files and `_SUCCESS`; `_work/` holds each job's `_SUCCESS` and job 1's attribute part
  files and nothing else; no `_temporary/` anywhere, neither as a file path nor as an (empty)
  directory (R3-MINOR-1(a)); every counted reject line is present under `rejects/`; the line
  counts of `reports/…/field-diagnostics/` and `reports/…/oversize-teams/` equal their counters
  (`FIELD_DIAGNOSTICS`, `OVERSIZE_TEAM_REPORT_LINES` and `OVERSIZE_AUTHOR_TEAM`; the test uses
  threshold 10 so the oversize report is not empty, R3-MINOR-1(b)); the kept attribute working
  lines equal job 1's `SOURCE_WORK_ATTRIBUTES` and, separately, mention-teams'
  `SOURCE_WORK_ATTRIBUTES` and the curated attribute lines (R3-MINOR-1(c); job 1 now counts
  `ScholarChain.Output` / `SOURCE_WORK_ATTRIBUTES` for its working lines); the root holds only
  `curated/`, `rejects/`, `reports/` and `_work/`. With job 2 inputs, `_work/` also holds
  `source-normalize/rekey/…` (job 5's input, kept) and both jobs' `_SUCCESS`. README job 4 adds
  `candidate-blocking/_SUCCESS` and the kept `candidate-blocking/blocks/part-*` files (PD1);
  README job 5 adds the three jobs' `_SUCCESS` and the kept `candidate-member-join/members/part-*`
  and `candidate-pair-features/pairs/part-*` files, and every job's rejects are checked (PD2).
  Work order HP1 adds `exact-identifiers/_SUCCESS` and job 1's kept
  `dblp-extract/occurrences/source=dblp/snapshot=<S>/` part files with their `_SUCCESS` (README job
  3's input); with ORCID inputs `orcid-normalize/_SUCCESS` and its kept occurrences too. The
  retention test above runs DBLP inputs only; the ORCID and job 3 parts are checked on the shared
  Phase 4 run (review R16 S5-MINOR-2): `ExactIdentifierSuite` "R16 S5-MINOR-2: ORCID and job 3
  retention: …" (reject lines of `orcid-normalize` and `exact-identifiers` equal their
  `REJECTED_RECORDS`, with `_SUCCESS`; the kept occurrence lines of all three normalizing jobs equal
  their `IDENTIFIER_OCCURRENCE_LINES`, each directory with `_SUCCESS`; both jobs' own `_SUCCESS` in
  `_work`; no `_temporary`; both job 3 reports with `_SUCCESS`, the conflict report lines equal
  `CONFLICT_KEYS - CONFLICT_REPORT_OMITTED`); job 2's kept occurrence directories each have their
  `_SUCCESS` (`SourceJobPolicySuite` "R4-MINOR-3 job 2: …", R16 S5-NIT-4). The retention test
  above runs `chunk-sorted-v1`, so the `refine-then-chunk-v1` directories (HP3) are checked on
  the refine run instead (work order HX3 item 7, review V4-MAJOR-1): `RefineSuite` "HX3 item 7:
  retention of the HP3 _work directories …" asserts that `candidate-blocking/oversize-members/`,
  `candidate-blocking/token-sizes/` and `candidate-refine/blocks/` are kept, each with `_SUCCESS`
  and only part files, and listed in the run report's `outputs`; that `candidate-refine`'s
  `_work` holds only its `_SUCCESS` and `blocks/`; that `candidate-blocking`'s `_work` holds only
  its `_SUCCESS`, `blocks/`, `oversize-members/` and `token-sizes/`; that `refined-blocks/` was
  promoted with `_SUCCESS`; and that no `_temporary` directory remains.
- Mention-teams input check (R3-MINOR-3): `MentionTeamsMapperSuite` "R3-MINOR-3: a split of a
  file the driver did not list fails the mapper's setup" runs the mapper's `setup` in a real Hadoop
  map context: listed works and attribute files pass; an unlisted file fails with "was not listed
  by the driver".
- **No agent deletes data.** Deleting data in S3 is human-only (CLAUDE.md security invariants;
  `docs/agents.md` §5, "Data destruction"); the guard blocks agent S3 deletes. Any cleanup
  beyond the two items above needs explicit human authorization.
- `rejects/` and `reports/` are **run evidence**: keep them as long as the run's curated output is
  kept (they explain its counts). The human deletes them together with that run's curated output,
  when the run is retired.
- `_work/` is **scratch**: it may be deleted by the human once the run has finished and its
  curated outputs and `counters.json` exist (`_SUCCESS` in every destination). It must not be
  deleted while a run with that run ID is still running. Locally (tests, `LocalSampleRun`), scratch
  directories are created under the test's own temporary directory and removed by the test suite.
- Any S3 lifecycle rule for these prefixes is infrastructure (Terraform by infra-engineer, applied
  by the human), not code in this module. None exists yet.

## Phase 5 evaluation run

How the Phase 5 evaluation sample (`datasets/eval/phase5/`, manifest `evaluation_sets.phase5-eval`)
is run through this stage with the command-line driver (work order HP5). The sample is not under
`datasets/samples/`, so no test and no `LocalSampleRun` reads it.

**Configuration file** (CONTRACTS.md §8.1; placeholders only, no secrets). The values are those of
the Phase 4 acceptance sample runs:

```hocon
scholarchain {
  config-version = 1
  hadoop {
    output-root = "file:///<scratch>/p5-real-run-a"
    oversize-team-threshold = 100
    max-block-size = 50
    oversize-block-policy = "refine-then-chunk-v1"
    reduce-tasks = 2
    blocking {
      title-prefix-words = 3
      title-word-min-length = 4
    }
  }
}
```

**Command** (from the repository root). The Test configuration is needed because the Hadoop client
is `Provided` and the SLF4J binding is test-scope (`build.sbt`, project `hadoop`); `Test / fork`
runs the driver in a forked JVM. The `-D` options are those of `TestSupport.localConf`: the local
runner, with its scratch directories outside the output root.

```sh
S=<scratch>; E=file://$PWD/datasets/eval/phase5; T=$S/p5-real-run-a-hadoop
sbt -batch "hadoop/Test/runMain scholarchain.hadoop.pipeline.HadoopDriver \
  -D mapreduce.framework.name=local -D fs.defaultFS=file:/// \
  -D hadoop.tmp.dir=$T/hadoop-tmp -D mapreduce.cluster.local.dir=$T/local \
  -D mapreduce.jobtracker.staging.root.dir=$T/staging \
  -D mapreduce.client.completion.pollinterval=100 \
  -D mapreduce.local.map.tasks.maximum=4 -D mapreduce.local.reduce.tasks.maximum=4 \
  -D mapreduce.task.io.sort.mb=16 \
  --config $S/hp5-run-a.conf \
  --input dblp:rolling-2026-11-16:$E/dblp/dblp-phase5-eval.real.xml \
  --input openalex:api-2026-11-16:$E/openalex/openalex-works-phase5-eval.real.jsonl \
  --input openalex:api-2026-11-16:$E/openalex/openalex-works-phase5-title-search.real.jsonl \
  --input crossref:api-2026-11-16:$E/crossref/crossref-works-phase5-eval.real.jsonl \
  --run-id run1:5a1e3c00-0000-4000-8000-000000000005 --started-at 2026-11-16T00:00:00Z"
```

The snapshot labels are the `snapshot.label` values of the four `.provenance.json` sidecars. A
second run with the same run ID and start time into another root (a config file that differs only
in `output-root`) gives byte-identical files except `run-manifest.json` and `counters.json` (and
their `.crc` files), which embed the output root and are identical after the root directory name
is replaced. The run's counts and part-file digests are run evidence under `docs/agent-runs/`, not
in this file.
