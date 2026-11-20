# ER-E1: ER-D carry-overs, review queue generator, labeling protocol (report and verification)

Assembled by the orchestrator. This is not human acceptance. **No labels exist or were created. No real queue was generated (DP-5).**

## Agent report (summary)

**Status:** BLOCKED-ON orchestrator §8.2. The agent may not claim COMPLETE without a full check, and the work order forbade it. Everything else is done, except NIT-B (partly done) and NIT-C (optional, not done).

**Timing:** 20:09:06 to about 20:22 CST, about 13 of 40 minutes. Two test runs: a test compile error, then 477 passed (+35: 29 ReviewQueueSuite, 6 AdjudicationWiringSuite).

### Files

- **New:**
  - `review/ReviewQueue.scala`
  - `review/Evidence.scala`
  - `review/QueueRun.scala` (with `Csv`)
  - `ReviewQueueSuite.scala`
  - `review/synthetic/SyntheticQueueFixtures.scala`
  - `src/test/resources/gold-set/queue/LABELING.md`
- **Modified:**
  - `AdjudicationSettings.scala`
  - `Adjudication.scala`
  - `ResolveRun.scala`
  - `AdjudicationWiringSuite.scala`
  - `ER.md` (carry-overs and §15)

### O20 carry-overs

| Item | Status |
|---|---|
| NIT-A | done: unknown and credential-like keys are reported by line number only (tested with hex and UUID-shaped secrets) |
| NIT-B | partly: the repeated-ID branch is tested, and a run-level refused persist is tested. A true verify-after-persist failure cannot be reached through `ResolveRun.run` without a fault-injection seam, so it is tested at store level only. |
| NIT-C | not done (optional) |
| NIT-D, NIT-E, Q3 | done (docs) |
| NIT-F | done: the `prompt-version` pattern `er-adjudication-prompt-v[0-9]{1,6}` is checked before lookup, and the configured version is recorded |

### Queue generator `er-review-queue-v1`

**Strata and quotas** (a priori, target 300):

| Stratum | Quota |
|---|---|
| Four hard-case strata | 30 each |
| Researcher path and outcome strata | 110 |
| Work path and outcome strata | 55 |
| Fill | 15, plus every shortfall |

**Sampling:** each candidate gets one primary stratum. Picks rotate round robin over 4 score bands, ordered by `sha256("er-review-queue-v1" LF candidateId)`.

**Split:** `sha256("er-review-queue-v1/split" LF candidateId)`, first 8 hex digits, mod 100 < 30 is dev. That gives about 30% dev and 70% test, frozen and recorded per row.

**Blinding:**
- no score, outcome, path, state, confidence, rule or reason in queue rows (tests scan both keys and values);
- items are ordered by `rq1:` ID;
- strata go only to `strata.jsonl` and the manifest, which the labeler is told not to open.

**Evidence and traceability:**
- names as written, source, record IDs, public URLs, title, year, venue, coauthors, affiliations, identifiers;
- for mentions, the work and the author position;
- each item cites its `mc1:` and both source records.

**Outputs** (written only to a given output directory; nothing is committed):
- `queue.jsonl`
- `queue.csv` (UTF-8, quoted, CRLF)
- `labels-template.csv` (blank label column)
- `strata.jsonl`
- `queue-manifest.json`

**QueueRun exit codes:** 0 written; 1 input unreadable; 2 usage; 3 output refused (any `labels` segment, in any case, or a non-empty directory). The labels-path refusal is lexical: symbolic links are not resolved.

### Labeling protocol (`LABELING.md`; orchestrator read it)

- MATCH, NON_MATCH and UNSURE are defined for researchers and for works.
- **The preprint versus published version rule is marked PROPOSED, PENDING HUMAN DECISION** (§3):
  - same author team and same contribution is a MATCH;
  - a substantially different paper, including an extended journal version of a conference paper, is a NON_MATCH;
  - otherwise UNSURE, with the note `preprint-rule-proposed`.
- Allowed evidence: the item and the linked public pages only. No pipeline outputs, no `strata.jsonl`.
- Labels go only into `gold-set/labels/`, written by the human only.
- UNSURE items are excluded from the metrics and counted.

The file holds no labels, no item IDs and no personal data.

### Agent risks

- The hard-case strata are heuristics validated only on synthetic data. Whether real data fills them is unknown until DP-5 (cohort bias, F2).
- A person-record side shows the ORCID iD and its identifiers only, no names.
- The agent noted a system instruction suggesting shell edits and did not follow it, because the work order forbids Bash file writes.

**Harness note:** a "stalled" notification arrived after the hand-back. All the files were last modified by 20:22:07, before my check started at 20:23:09, so it is spurious.

## Orchestrator verification (§8.2, monitored per H16)

- **Path check:** exactly the 11 reported files changed. **No path containing `labels` exists anywhere in the module** (`find`). No sbt process left.
- **Full check:** `sbt -batch check > <scratchpad>/orch-er-e1-check.log 2>&1`, 20:23:09 to 20:34:18 CST (655 s). **sbt exit=0.**

  | Suite | Passed | Failed |
  |---|---|---|
  | Python | 378 | 0 |
  | core | 384 | 0 |
  | entity-resolution | 477 (was 442) | 0 |
  | hadoop | 257 | 0 |
  | tests | 34 | 0 |

  markTestRun wrote `inputs-sha256=5fa3dbc4fd2db79d75adae48edd6c417a751fa1d96913e2b9ed95cd757546694` over 375 files.
- **Stop hook:** it refused one turn while this check ran. The hook's run timed out after a lock wait and wrote no failure record.

## Next

- Review R-ER-E1 (read-only).
