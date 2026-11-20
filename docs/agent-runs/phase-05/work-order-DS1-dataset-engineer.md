# Work order DS1: dataset-engineer, bounded real evaluation sample for Phase 5

**Authorized by the human 2026-11-15** (`prompt.md` §2, §5; decision register H8). This order was written while ER-A ran; it is dispatched after ER-A is verified, with dataset-engineer as the only editing agent at that point.

## Rules

- **Budget:** 75 minutes wall-clock, hard. Run `date` at the start and after every few steps. When over budget, stop and return FAILED or BLOCKED-ON, stating what is done.
- **Writes:** only `datasets/**`. Do not touch modules, tests, build files or docs.
- **Download limits:**
  - At most **100 MB of new downloads in total** for the whole order, summed over every request.
  - Determine sizes before downloading, and keep a running byte count in the evidence.
  - If the total would exceed 100 MB, stop and return BLOCKED-ON human.
  - Downloads go through bounded, resumable scripts under `datasets/scripts/`. WebFetch is only for reading license and documentation pages.
- **Requests to services:**
  - Polite, sequential requests with delays, no parallel flooding.
  - **Do not send the human's name or email in any request** (no `mailto` parameter, no contact header). Use a generic client name such as `ScholarChain-dataset-sampler/1.0`.
  - Use the OpenAlex and Crossref public APIs anonymously.
- **Privacy (H8, D1):**
  - **Do not download ORCID person records.** ORCID iDs that already appear inside OpenAlex or Crossref work records may be kept as identifiers.
  - Do not add biographies, emails or other personal fields beyond what the existing schemas already keep.
- **Repository size:** commit at most **10 MB in total** for the new sample files, uncompressed.
- **Off limits:** no AWS. Do not stage, commit or push. Report guard blocks verbatim and never retry them. Keep Markdown and `.*` out of Bash command text.

## Read first

- `.claude/agents/dataset-engineer.md`.
- `datasets/dataset-manifest.yaml`.
- `datasets/scripts/fetch_sample.py` and `dslib.py`: how the Phase 3 real samples were fetched.
- `datasets/schemas/*.md`.
- `datasets/evidence/dblp/*` (license and DTD evidence, including `dtd-author-attributes.json`).
- `modules/core/CONTRACTS.md` §2.1 (source record IDs) and the X1 deferral (about lines 1449-1452).
- `modules/hadoop/HADOOP.md`: the accepted DBLP input format and how the Hadoop driver takes input paths.
- `modules/hadoop/src/test/scala/scholarchain/hadoop/LocalSampleRun.scala:44-94` and `TestSupport.scala:29`: which committed samples the tests and the sample run read.

## Goal

A traceable, real, cross-source sample that gives Phase 5 enough genuine candidate pairs for at least **200 human labels**, across both candidate kinds and across easy and hard cases.

## Design (required unless you show it is impossible, with evidence)

1. **Researcher cohort (deterministic, documented):**
   - About 30–50 author name groups.
   - It must include known-ambiguous common names (several surname-plus-initial groups with many distinct people) and distinctive names.
   - Record exactly how the cohort was chosen. **Do not choose by any matching outcome.**
2. **DBLP:**
   - About 400–800 publication records for the cohort, in the record format that the existing Hadoop DBLP parser accepts **unchanged**.
   - If the only bounded route returns a different XML wrapper or author attributes (for example PID-bearing person or record pages, deferred item X1), any transformation must be:
     - deterministic, scripted and documented in the manifest;
     - kept to selecting elements;
     - free of edits to field content.
   - If it is not possible without parser changes, return BLOCKED-ON hadoop-engineer with evidence, and continue with the OpenAlex and Crossref parts.
3. **OpenAlex and Crossref:** the same works by DOI, where the DOI exists. Also include OpenAlex records for a small number of works *without* DBLP DOIs, if that is cheap, so that work resolution has non-trivial cases.
4. **Placement:**
   - New files go under a clearly separated Phase 5 path, for example `datasets/samples/<source>/phase5-eval/`.
   - Every file has its `.provenance.json` sidecar: snapshot label, retrieval time, URLs or query, `record_count`, sha256, license.
   - Every file is listed in the manifest, so the validator passes.
   - Check that adding them does not change any existing Hadoop test input or pinned digest. If a test globs whole sample directories, say so and choose a path that avoids it.
5. **Licenses:**
   - DBLP is CC0, already on record.
   - Record the OpenAlex and Crossref terms from their official pages, with an evidence file each.
6. **Validation:**
   - Extend the dataset tests only as needed (manifest, sidecars, sizes, no forbidden personal fields).
   - The full check must stay under 600 s. It ran 543–555 s recently, so keep new Python tests fast.
7. **Coverage note** for entity resolution, in the evidence:
   - which identifier namespaces actually occur: DOI, arXiv, ORCID, OpenAlex W and A, Semantic Scholar, repository URL;
   - counts per source and how many works have a DOI.

## Validate

1. `python3 -B -P datasets/scripts/validate_manifest.py`.
2. `python3 -B -P -m unittest discover -s datasets/tests`.
3. The full check, in the foreground:

   ```
   sbt -batch check > <scratchpad>/ds1-check.log 2>&1; echo "sbt exit=$?"
   ```

## Report

The §7 contract, plus:
- the cohort rule;
- every request family with total bytes downloaded, against the 100 MB cap;
- the committed bytes, against the 10 MB cap;
- files and sha256;
- licenses;
- the namespace coverage table;
- any transformation;
- the exact check result: exit status, time, counts and hash.
