# ScholarChain Hadoop stage: jobs 1 and 6 (package B)

Owner: hadoop-engineer (`modules/hadoop/**`). Contracts come from `modules/core/CONTRACTS.md`
(records §5.3, envelope §6.1, layout §6.2, normalization §2.2, configuration §8.1). This file
documents the Hadoop-owned decisions: the job graph, the key-value contracts, the partition
strategy, the duplicate policy, the entity table, the reject format and the report formats.

## Job graph

Three real `org.apache.hadoop.mapreduce` jobs, run in order by `HadoopPipeline.run` (driver:
`scholarchain.hadoop.pipeline.HadoopDriver`, a Hadoop `Tool`), each through
`Job.waitForCompletion` with the framework's shuffle and sort:

```text
DBLP XML ──[1 dblp-extract]──> curated/works/source=dblp/snapshot=S/run=R/           + rejects
works    ──[2 mention-teams]─> curated/mention-teams/…, curated/author-mentions/source=dblp/snapshot=S/…
                                + reports oversize-teams, team-stats; rejects
teams    ──[3 mention-pairs]─> curated/mention-authorships/…, curated/mention-pair-candidates/…
                                + rejects
```

Job 1 of the README is MapReduce job 1 (works with their ordered author mentions embedded in
`WorkRecord.authors`); its standalone `author-mentions` files are re-keyed by `mentionId` in
MapReduce job 2 so that the §6.1 line order holds. README job 6 is MapReduce jobs 2 and 3: the
shuffle keyed by work (`sw1:`) builds teams, and a second shuffle keyed by `mentionId` and `pairId`
writes authorships and pairs (with `MentionPairs.consolidate`) sorted by their record keys.

## Mapper and reducer key-value contracts

All map-output keys and values are `Text`. A key is `<tag>\t<parts>`; a value is `L` + a canonical
record line, or `J` + an internal envelope (JSON) for rejects and job 1 records. These encodings
never leave one job.

| Job | Map input | Map output key → value | Reduce output |
|---|---|---|---|
| 1 `dblp-extract` | `DblpXmlInputFormat`: (record start byte offset, raw record) | `W\t<snapshot>\t<DBLP key>` → envelope (work line or reject); `R\t<input URI>\t<20-digit offset>` → reject envelope (no readable key) | `works/snapshot=<S>/part-*`, `rejects/part-*` |
| 2 `mention-teams` | `TextInputFormat` over job 1 works: (offset, WorkRecord line) | `T\t<sw1>` → work line; `M\t<snapshot>\t<am1>` → AuthorMention line; `R\t…` → reject | `mention-teams/part-*`, `author-mentions/snapshot=<S>/part-*`, `oversize-teams/part-*`, `team-stats/part-*`, `rejects/part-*` |
| 3 `mention-pairs` | `TextInputFormat` over job 2 teams: (offset, MentionTeam line) | `A\t<am1>` → MentionAuthorship line; `P\t<mp1>` → MentionPairCandidate line (n(n-1)/2 per team, generated one at a time); `R\t…` → reject | `mention-authorships/part-*`, `mention-pair-candidates/part-*`, `rejects/part-*` |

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
`mention-pairs`.

## Record boundaries (job 1 input format)

`DblpRecordScanner` is lexical: every byte position holding `<` + a record element name (`article`,
`inproceedings`, `proceedings`, `book`, `incollection`, `phdthesis`, `mastersthesis`, `www`,
`data`) + space, tab, CR, LF, `>` or `/` starts a record. That test reads only the next 16 bytes, so
every split reader sees the same record starts; a split returns the records that start inside it
and reads past its end to finish the last one. A record ends at its own end tag; without one, at
the next record start, `</dblp` or end of input (`UNCLOSED_RECORD`), or at the byte limit
`scholarchain.hadoop.dblp.max-record-bytes` (default 16 MiB, `OVERSIZE_RECORD`). Compressed input
(any Hadoop codec, for example `.gz`) is not split. The XML declaration's encoding must be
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
- `title` = all inner text of `title`; `normalizedTitle` = `TextNormalization.title` of the inner
  XML (DTD entities resolved, markup and predefined entities left for the rule, so they are removed
  and decoded exactly once).
- `year` = four digits in 1000..9999 (else `MALFORMED_YEAR`); `venueId` = null (no core rule
  derives a DBLP venue key from a record, and none is invented).
- Authors: one `AuthorMention` per `author` in document order; `editor` elements are not team
  members. `rawName` = trimmed text, `normalizedName` = `name-norm-v1`, `orcid` = the normalized
  `@orcid` (an invalid one rejects the whole record, `INVALID_ORCID`), no `sourceAuthorIds` (the
  bulk XML supplies no PID).
- `www` records are not publications and core has no record for them: `UNSUPPORTED_RECORD_TYPE`.
- Extracted but not representable in core records: `ee` links beyond the first DOI and arXiv ID,
  `url`, record type, `journal`/`booktitle` text, `crossref`, `publtype`, `mdate` (contract gap
  reported to domain-engineer).

## Duplicate-key policy `dblp-duplicate-key-v1`

Job 1 groups records by (snapshot, DBLP key). One record: written or rejected. Several records whose
decoded raw text is identical (SHA-256) and valid: one work is written, `DUPLICATE_RECORDS` +=
copies - 1. Otherwise every record of the key is rejected: valid ones with `DUPLICATE_KEY_CONFLICT`
(`CONFLICT_RECORDS`), invalid ones with their own reason. No record is chosen by input order. In
jobs 2 and 3, records with one key (a source work read from two snapshots, or one pair or mention
read twice) must be equal except provenance, whose `sourceRecordIds` and `upstreamSnapshots` are
unioned and sorted (§4.3, §4.5); any other difference is a `RECORD_CONFLICT` reject.

## Oversize teams (P4-9)

A team with more authors than `oversize-team-threshold` is counted (`OVERSIZE_AUTHOR_TEAM`) and
listed in `reports/hadoop/run=R/oversize-teams/` (`oversize-team-v1`: source work, work ID, record
key, team size, pair count, threshold). All of its pairs are emitted.

## Counters

Group `ScholarChain`: `INPUT_RECORDS`, `ACCEPTED_RECORDS`, `REJECTED_RECORDS`, `DUPLICATE_RECORDS`,
`CONFLICT_RECORDS`, `OVERSIZE_BLOCK` (defined for package D; 0 here), `OVERSIZE_AUTHOR_TEAM`,
`EMITTED_PAIRS`, `MISSING_KEY`, `SCHEMA_FAILURE`. For job 1, `INPUT = ACCEPTED + REJECTED +
DUPLICATE`. Further groups: `ScholarChain.RejectReason` (one counter per reason code),
`ScholarChain.Output` (records per output, `PAIRS_EXPANDED_BEFORE_CONSOLIDATION`),
`ScholarChain.DblpRecordType`, `ScholarChain.Links`, `ScholarChain.TeamSize` (histogram buckets).

## Reject format `reject-v1`

One JSON object per line (`Json.canonicalLine`), gzip part files under
`{root}/rejects/{job}/run=R/` with `_SUCCESS`: `format` (`reject-v1`), `job`, `source`, `snapshot`,
`runId`, `inputUri`, `locator` (`byte-offset=<n>`, `line-offset=<n>` or `key=<record key>`),
`recordId` (raw key or null), `reasonCode`, `reason`, `excerpt` (at most 240 characters from the
start of the raw record; never abstract text), `excerptTruncated`. Lines are in shuffle-key order.

Reason codes: `UNCLOSED_RECORD`, `OVERSIZE_RECORD`, `UNDEFINED_ENTITY`, `XML_PARSE_ERROR`,
`MISSING_KEY`, `MALFORMED_KEY`, `UNSUPPORTED_RECORD_TYPE`, `MALFORMED_MDATE`, `MALFORMED_YEAR`,
`EMPTY_AUTHOR`, `INVALID_ORCID`, `MISSING_TITLE`, `UNNORMALIZABLE_TITLE`, `SCHEMA_FAILURE`,
`DUPLICATE_KEY_CONFLICT`, `RECORD_CONFLICT`.

## Paths, idempotency, compression, determinism

- Curated output: `CuratedLayout`; run manifest: `CuratedLayout.runManifest`, one canonical line,
  created with overwrite disabled before the first job (stage `hadoop-dblp`, inputs = every file
  read with its snapshot, parameters = the §8.1 values used, policy versions listed).
- Rejects `{root}/rejects/{job}/run=R/`; reports `{root}/reports/hadoop/run=R/` (`counters.json`,
  `oversize-teams/`, `team-stats/`); job working output `{root}/_work/hadoop/run=R/{job}/` (not
  data, kept for inspection; a human may remove it).
- A run never overwrites or deletes: a second run with the same run ID and root fails on the
  manifest; every destination must be empty.
- Map output: `DefaultCodec`. Final output: gzip, one stream per file, written with
  `java.util.zip.GZIPOutputStream` (no time or name in the header). Speculative execution is off.
- Determinism: shuffle sort and stable partitions fix line order; reducers sort their values before
  deciding; no task shares mutable state with another; the start time is injected. Two runs of one
  input give equal output after replacing the run ID; the same input and run ID give byte-identical
  files (tested).
