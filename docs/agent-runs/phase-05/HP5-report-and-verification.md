# HP5: report and orchestrator verification

## Agent report (hadoop-engineer; the agent's claims, summarized)

- **STATUS:** COMPLETE, in about 4 minutes against a 45-minute budget. No guard blocks.
- **Repository change:** a new `modules/hadoop/HADOOP.md` section, "Phase 5 evaluation run" (+55 lines, Markdown only). No code changed.

**Runs:**
- Two `HadoopDriver` runs (`hadoop/Test/runMain`, the Phase 4 acceptance form), each exit 0 in about 40 s.
- Configuration (`CONTRACTS.md` §8.1):
  - `refine-then-chunk-v1`
  - `max-block-size` 50
  - `oversize-team-threshold` 100
  - `reduce-tasks` 2
  - `title-prefix-words` 3
  - `title-word-min-length` 4
- Inputs:
  - DBLP `rolling-2026-11-16`
  - OpenAlex (both files) and Crossref, `api-2026-11-16`
- Run ID `run1:5a1e3c00-0000-4000-8000-000000000005`; `started-at` `2026-11-16T00:00:00Z`.
- Outputs are in the session scratchpad: `p5-real-run-a` and `p5-real-run-b`.

**Parsing (review R-DS1 F1 resolved):**
- **0 rejects in every job.**
- `dblp-extract` accepted 535 of 535: 430 inproceedings, 94 incollection, 11 book; 460 DOI links.
- `source-normalize` accepted 886 of 886: OpenAlex 439, Crossref 447.

**Curated volumes:**

| Source | Works | Author mentions |
|---|---|---|
| DBLP | 535 | 2,303 |
| OpenAlex | 439 | 1,933 |
| Crossref | 447 | 1,942 |

- The largest team has 29 authors (the same work in all three sources).

**Exact-identifier occurrences:** 8,063 in total.

| Namespace | Occurrences |
|---|---|
| doi | 2,083 |
| openalex | 2,659 |
| orcid | 2,786 |
| dblp | 535 |

**Candidates:**
- **MENTION_MENTION 20,935** and **WORK_WORK 37,643**, total 58,578.
- Feature set `hadoop-preliminary-features-v1`; there are no score, confidence, threshold or decision features.

**Blocking and recall bound:**
- 31 oversize blocks (18 mention, 13 work), all refined at level 1.
- **NOT_EMITTED:**
  - MENTION_MENTION: 39,271 of the 42,424 pairs implied in its oversize blocks.
  - WORK_WORK: 62,327 of 63,356.
- These counts are the upper bound on recall lost to blocking.
- All 18 oversize mention blocks are East Asian surname-plus-initial keys (consistent with the DS1 cohort bias).
- The largest block is WORK_WORK `title-token-v1:based` (242 members).

**Determinism:**
- 348 files in each tree; 344 are byte-identical, including all curated files except the run manifest.
- The only differences are `run-manifest.json` and `counters.json` and their `.crc` files, which embed the output root (documented since HX7). They are equal once the root is replaced by a placeholder.

**`match-candidates` sha256:**
- `part-r-00000.jsonl.gz`: `2ba52a59…80cf64c0bf`
- `part-r-00001.jsonl.gz`: `f781b67a…3d57593e`

## Orchestrator verification

- `git status`: only `modules/hadoop/HADOOP.md` is modified under `modules/hadoop`.
- The sha256 of both `match-candidates` part files in run A and in run B equal the reported values.
- Reject part files in run A total 0 lines.
- `sbt -batch check` (§8.2): see the ledger entry for the result.

## Consequences for Phase 5

1. The real candidates for entity resolution and the review queue are in run A. The run is reproducible from the command in `HADOOP.md`; the outputs are not committed.
2. The evaluation must report **candidate-level recall** separately from the **blocking loss**, stating the NOT_EMITTED bound above. Same-person pairs whose given names are written differently (for example "Y. Liu" and "Yang Liu") can fall into different level-1 refine groups and never become candidates. The size of that loss is not measured.
3. The cohort bias (R-DS1 F2) is visible in the blocking: every oversize mention block is an East Asian name key.
