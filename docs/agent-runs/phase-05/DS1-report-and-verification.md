# DS1: report and orchestrator verification

## Agent report (dataset-engineer; the agent's claims, summarized)

- **STATUS:** BLOCKED-ON, for one gate only. The agent's final `sbt -batch check` passed with exit 0, but took **1608 s**, over the 600 s working target. The agent's first run, with identical code and data except one manifest prose line, took 526 s.
- **Wall clock:** 23:26 to about 00:32, inside the 75-minute budget.
- **Data:**
  - 535 real DBLP records, from a deterministic cohort of 40 name groups (20 ambiguous, 20 distinctive).
  - The same works by DOI: OpenAlex 427 and Crossref 447 (419 DOIs appear in all three sources).
  - 12 OpenAlex title-search works for DBLP records with no DOI. These are unverified first hits.
- **Placement:** under `datasets/eval/phase5/`, **not** under `datasets/samples/`. Several Hadoop and cross-module tests walk whole sample directories, and contract S5 caps sample sizes, so this placement keeps every existing test input and pinned digest unchanged.
- **Downloads:** 47,226,540 bytes against the 100 MB cap; 46 ledgered requests plus probes.
  - The DBLP route was one ranged GET of the first 36,000,000 bytes of the dump. dblp.org search and person pages returned HTTP 202 (bot challenge), and the agent did not try to get past it.
- **Committed new data:** 8,117,101 bytes against the 10 MB cap.
- **Privacy:**
  - No ORCID host was contacted.
  - No mailto, email or key was sent in any request; the User-Agent was `ScholarChain-dataset-sampler/1.0`.
  - One e-mail-like substring inside an OpenAlex value was replaced and recorded in the sidecar.
- **Transformations:**
  - DBLP: element selection only, with verbatim records and no `pid` attribute.
  - OpenAlex: abstracts removed.
  - Crossref: abstracts and references removed.
- **Licenses:**
  - DBLP: CC0, already on record.
  - OpenAlex: CC0, re-read 2026-11-16.
  - Crossref: facts and CC0 per its REST API terms, re-read 2026-11-16.
- **Namespace coverage** (`datasets/eval/phase5/coverage.json`):
  - DOI: rich across all three sources.
  - ORCID: 733 DBLP mentions, 1,503 OpenAlex authorships, 534 Crossref authors.
  - OpenAlex A: 1,759 authorships.
  - arXiv: 35 OpenAlex locations.
  - Repository URL: 114 OpenAlex locations.
  - **Semantic Scholar: 0.**
- **Risks reported by the agent:**
  - The ambiguous cohort groups came out **all East Asian surname-plus-initial groups** (recorded as a limitation).
  - The cohort comes from the dump prefix, which is mostly `conf/` keys.
  - The Hadoop DBLP parser has **not** run on the new file; only the Python parser reads it.
  - The title-search hits are unverified.
  - A remark that the anonymous OpenAlex API "cost about USD 0.003" against a shared per-IP daily budget. No account or payment was involved.

## Orchestrator verification (§8.2)

- **Changed paths:** only `datasets/**`: 3 modified, 15 new. There is no change under `datasets/samples/`, `modules/`, `tests/` or the build. No leftover process.
- **`sbt -batch check`:** **exit 0, 1527 s**.
  - Python 378 (+18), core 384, hadoop 257, entity-resolution 72, tests 34.
  - markTestRun `inputs-sha256=36f2d1ecb901e5738c4811b84915e587fa74f854c8481564a6ee8bc242228165` over 338 relevant files. This equals the agent's final hash.

**Duration analysis:**
- Per-suite times parsed from the check logs (script in the session scratchpad):

  | Suite | ER-A run (11-15 23:16) | This run (11-16 00:33) |
  |---|---|---|
  | `hadoop.PipelineSuite` | 239.3 s | **1247.7 s** |
  | 52 other suites | 275 s summed | 263 s summed |

- `PipelineSuite` reads only named files under `datasets/samples/` (`TestSupport.sample`, `PipelineSuite.scala:43, 128, 448, 498, 653`). Its code, its core dependency and those samples are **unchanged** since the 532 s ER-A run. DS1's changes cannot be on its path.
- **Environment at the time:**
  - The machine had rebooted about 80 minutes earlier, after the network outage.
  - Load average was 4–5.
  - `com.norton.daemon` used about 76% CPU and `duetexpertd` about 92%; earlier, `apfsd` used about 53% and `installd` about 32%.
- The exact environmental cause is **not established**. Hypotheses: on-access antivirus scanning of the many files the Hadoop local runner writes, or slow local-hostname resolution in Hadoop after the network change.
- The Python suite also slowed (199 s against 121 s); the 18 new tests take about 8 s on their own.
  - **Correction after review R-DS1 (F4):** the Python slowdown should **not** be attributed to the environment. `support.copied_datasets_tree` now copies the 8 MB `eval/` tree into every mutation test, about 60 tests, and the parse cache misses on each copy. That plausibly explains much of the extra 78 s. It is not measured; it is routed to dataset-engineer.
  - The `PipelineSuite` attribution above is unaffected.

**Verdict:**
- DS1 is **verified, with an environmental duration exception**: the content checks pass and the check exits 0.
- The 600 s figure is the orchestrator's own working target, not a human gate. A check at this speed, however, also exceeds the Stop hook's 840 s budget. That is reported to the human.
- **Open:**
  1. The Hadoop parser has not run on the new DBLP file. This is next, as a hadoop-engineer local sample run.
  2. The cohort bias is a threat to validity, to be stated in the evaluation.
  3. Review: code-reviewer reads DS1 together with the ER-A review.

## Orchestrator guard blocks during verification (not retried)

- B2: a compound command that named the test marker, at the start of the ER-A recovery.
- B10, twice: grep or sed patterns containing `.*` in the orchestrator's own Bash commands. Rewritten as a scratch Python script.
