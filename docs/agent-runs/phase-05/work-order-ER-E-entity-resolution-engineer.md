# Work order ER-E: entity-resolution-engineer, review queue, labeling protocol, evaluation harness

**Authorized by the human 2026-11-15** (`prompt.md` §3 item 12, §4 "ER-E", §7, §8; H9, H13). Owner: entity-resolution-engineer, the only editing agent running.

**No labels are created.** The agent never writes, pre-fills, suggests or infers a gold label, and never runs the evaluation as if labels existed.

## Rules

- **Budget:** 75 minutes wall-clock, hard. Run `date` at the start and after every 3-4 edits. When over budget, stop and return FAILED or BLOCKED-ON.
- **Writes:** only `modules/entity-resolution/**`, **with the Edit or Write tools only**. **Never any path under `gold-set/labels/`** (human-owned, P13). The queue, protocol and empty template go under `src/test/resources/gold-set/queue/` (or another non-`labels` path), never under `labels/`.
- **Test fixtures with synthetic labels:**
  - They live under a test-fixture path clearly named `synthetic`, never under `gold-set/`.
  - They are used only to test the arithmetic.
  - They are never reported as results.
- **Off limits:** no network, no AWS, no new dependency. Do not stage, commit or push. Report guard blocks verbatim and never retry them.

## Read first

- `ER.md`.
- README.md lines 1229-1247 (evaluation and gate), 2089, 2129-2139 (freeze raw outputs, threats to validity, negative results remain) and 3109.
- `HP5-report-and-verification.md` (NOT_EMITTED bound).
- `review-R-DS1.md` (cohort bias F2).
- `decision-register.md` H9 and H13.

## Deliverables

1. **The review queue generator**, version `er-review-queue-v1`, deterministic, from a resolution run's outputs and the curated index.
   - **Strata:**
     - candidate kind (researcher, work);
     - match path and outcome (exact, deterministic, probabilistic accepted, rejected, unresolved, LLM-eligible, conflict);
     - score band;
     - **hard-case strata:** the same surname and initial with different full names; different DBLP homonym suffixes; same-name pairs across sources; work pairs with a high title similarity and different DOIs.
   - **Size:** a target of **300 items**, documented quotas per stratum, sampling by sha256 of `(queue version, candidate ID)`. Never sample on labels.
   - **Split:** assigned **before labeling** by a hash of the candidate ID: about 30% dev and 70% test (at least 200 test items when fully labeled). It is recorded in the queue and frozen.
   - **Blinding:** the items show **no score, outcome, path, state or confidence**.
   - **Evidence for a human:**
     - per side: names as written, source, record ID and a public URL (`https://dblp.org/rec/<key>`, `https://doi.org/<doi>`, `https://openalex.org/<W|A…>`, the ORCID page), title, year, venue, coauthors, affiliations, identifiers;
     - for mention pairs: the work each mention belongs to and its author position.
   - **Traceability:** each item cites its `mc1:` and both source records.
   - **Outputs:** `queue.jsonl` (canonical) and `queue.csv` (spreadsheet-compatible, UTF-8, quoted).
2. **The labeling protocol** (`LABELING.md` beside the queue):
   - Outcomes: MATCH, NON_MATCH and UNSURE, with precise definitions for researcher identity and for work identity (whether a preprint and its published version are the same work must be decided **and written down**; ask the human through the orchestrator if the protocol cannot fix it).
   - Allowed evidence: the item's evidence and public pages.
   - What to record: item ID, label, labeler initials, date, optional note.
   - That labels go into `gold-set/labels/` and are written **only by the human**.
   - The UNSURE handling: excluded from the metrics and counted.
   - An empty template `labels-template.csv`: headers and item IDs, label column blank.
3. **The evaluation harness**, package `scholarchain.er.eval` (and a runner `EvaluateRun`):
   - Reads the label files **read-only** from the labels directory.
   - Checks a label-manifest sha256, if present: freeze and tamper detection.
   - Joins labels to the decisions of a given resolution run.
   - **Refuses to report metrics** — the status line `BLOCKED ON HUMAN LABELING`, with the counts — when no qualifying labels exist or fewer than 200 non-UNSURE test labels exist. A partial report may be produced only when explicitly flagged, and it states the counts.
   - **Metrics**, each **per kind** (researcher, work) and **per path** (exact-id, deterministic-bibliographic, probabilistic, llm-adjudicated):
     - a confusion matrix of the four outcomes against the label;
     - precision, recall and F1, with a documented treatment of UNRESOLVED and CONFLICT (counted as non-accepts for recall; reported as abstentions; coverage = decided ÷ total);
     - the unresolved rate;
     - Wilson 95% intervals;
     - denominators and exclusions.
   - **Threshold sensitivity:** recompute probabilistic outcomes over a grid of accept and reject thresholds from the stored scores. **On the dev split only**, for any choice; the test split is reported only for the frozen policy.
   - **Error analysis:** list up to 10+ false positives and 10+ false negatives per kind, with their evidence.
   - **Recall caveat:** candidate-level recall versus the blocking loss. State the HP5 NOT_EMITTED bound, and say that pairs never generated cannot be measured by this gold set.
   - **Threats to validity:** cohort bias, a single labeler, DBLP-suffix circularity, and the unverified title-search hits.
   - **Output:** `evaluation.json` and `evaluation.md` under the run directory.
4. **Leakage guards** (README gate "no data leakage from evaluation labels into matching logic"):
   - The scoring, policy, cluster and adjudication packages never reference `scholarchain.er.eval`, a labels path, or the label reader.
   - Enforce this with a test that scans those packages' sources and compiled class dependencies (choose a reliable method and document it).
   - Labels exist only on the test classpath and the evaluation runner path.
   - Policy values carry their a priori rationale; any later tuning needs the dev split and a new policy version.
5. **The real queue (generated, not labeled):**
   - Run the generator on the real resolution run from HP5 run A, as produced by ER-B2 and ER-C.
   - Commit the queue, the protocol and the empty template in the module, with the queue's sha256 in ER.md.
   - Report the per-stratum counts, and say plainly whether the hard-case strata could be filled (cohort bias).

## Tests (at least 35 new)

- Stratification quotas and determinism.
- The split is stable and independent of labels.
- Blinding: no score or outcome fields in queue rows.
- Traceability.
- Metric arithmetic on **synthetic** fixtures, including the Wilson intervals and the UNRESOLVED and CONFLICT treatment.
- Per-kind and per-path separation.
- The refusal below 200 test labels.
- Label tamper detection.
- Threshold sensitivity uses the dev split only.
- The leakage scan.
- The CSV round trip, including commas, quotes and Unicode.

## Validate

1. `sbt -batch "entityResolution/test"`.
2. Real queue generation.
3. `EvaluateRun` on the real run with the empty labels directory **must print `BLOCKED ON HUMAN LABELING`**.
4. The full check once, at the end:

   ```
   sbt -batch check > <scratchpad>/er-e-check.log 2>&1; echo "sbt exit=$?"
   ```

   Do not end the turn before it finishes.

## Report

The §7 contract, plus:
- the queue statistics;
- the protocol summary;
- the evaluation output on the empty labels;
- the leakage-guard method;
- the test counts;
- the check result.

## Split note (orchestrator, 2026-11-17)

ER-E runs as two bounded, sequential orders under the H16 pattern: a hard editing budget, the agent runs only `entityResolution/test`, and the orchestrator runs and monitors the full check.

- **ER-E1:**
  - the O20 carry-overs from R-ER-D2b-2 (NITs A–F);
  - deliverable 1, the queue generator;
  - deliverable 2, the labeling protocol and the empty template mechanism.

  It uses synthetic tests only.
- **ER-E2:** deliverable 3 (the evaluation harness and `EvaluateRun`) and deliverable 4 (leakage guards). It is dispatched after ER-E1 is verified and reviewed.

**Deliverable 5 and Validate steps 2–3 (the real queue on HP5 run A) are blocked on DP-5.** A ResolveRun on HP5 run A exits 1 on the collisions and writes no resolution run. These steps run after the human decides DP-5. No real queue is generated before then.

## ER-E2 split (orchestrator, 2026-11-18, after R-ER-E1-3 APPROVE, the H17 gate)

ER-E2 runs as two bounded, sequential orders under the H16 pattern:

- **ER-E2a:**
  - the label reader with its tamper check;
  - the join;
  - the refusal (`BLOCKED ON HUMAN LABELING`);
  - the per-kind, per-path metrics with stratum weighting (O21 Q4) and Wilson intervals;
  - the split recompute (NIT-10);
  - `EvaluateRun` with its outputs;
  - deliverable 4, the leakage guards;
  - the R-ER-E1-3 NITs 1–4.
- **ER-E2b:** threshold sensitivity (dev only), error analysis, the recall caveat (the HP5 NOT_EMITTED bound) and threats to validity. It follows once ER-E2a is verified and reviewed.

**Deliverable 5 and Validate steps 2–3 stay blocked on DP-5.**
