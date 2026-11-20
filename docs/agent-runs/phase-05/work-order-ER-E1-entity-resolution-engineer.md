# Work order ER-E1: entity-resolution-engineer, ER-D carry-overs, review queue generator, labeling protocol

**Authority:**
- `work-order-ER-E-entity-resolution-engineer.md` (authorized 2026-11-15; H9, H13), deliverables 1–2, under its split note;
- O20, the R-ER-D2b-2 carry-overs.

Owner: entity-resolution-engineer, the only editing agent running.

**No labels are created.** Never write, pre-fill, suggest or infer a gold label. **Never write any path under `gold-set/labels/`** (human-owned, P13). Queue files, the protocol and the template mechanism go under a non-`labels` path, for example `src/test/resources/gold-set/queue/`.

**No real queue.** It is blocked on DP-5 (split note). Synthetic fixtures only, under a path clearly named `synthetic`.

## Rules (H16 pattern)

- **Budget: 40 minutes of editing, hard. Stop editing at the limit.**
  - Run `date` at the start and after every 3 edits.
  - Report unfinished items as not done.
- **Validation:**
  - Run only `sbt -batch "entityResolution/test" > <scratchpad>/er-e1-test.log 2>&1; echo "sbt exit=$?"`, at most twice.
  - **Do NOT run the full check.**
  - Report as soon as the tests pass.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools only.
  - Make no Bash file writes.
  - Tests use temporary directories.
- **Off limits:**
  - no network, AWS or dependency;
  - no change to core, `Pipeline.decideAll`, `Clusters.run`, the formulas, or the template and schema resources;
  - no staging or committing;
  - no `pkill`, and no `timeout` wrapper.
  - Report guard blocks verbatim and never retry them.
  - Keep globs, `.*` regex words, Markdown and the test-marker path out of Bash text. Use the Read tool.
- **Tool note:** the Edit and Write tools decode a typed backslash-u escape into the literal character. Use a code-point helper and hex spelling.
- **Scratchpad:** `<scratchpad>`.

## Items (priority order)

1. **O20 carry-overs (R-ER-D2b-2):**
   - **NIT-A:** settings errors never contain key text. Unknown and credential-like keys are reported by line number only, and the error may list the fixed known keys. Test it.
   - **NIT-B:** a run-level test for a verify failure after a persist that publishes nothing.
   - **NIT-C:** optional. Run the decision-against-provenance checks in memory before the persist.
   - **NIT-D:** the stale docs: ER.md:1791-1792 and the diagnostic `CodeVersion`; the code-version mentions in §11 and §13; mark the superseded §14.6 lines.
   - **NIT-E:** document that the LLM rows in `resolved-decisions` are derived and not permit-checked.
   - **NIT-F:** record the configured prompt version in `adjudicationVersions`, and validate `prompt-version` against a pattern before any resource lookup.
   - **O20 Q3:** a retention note in ER.md §14.6. Nothing is deleted automatically.
2. **Queue generator** (parent deliverable 1), `er-review-queue-v1`, in a new package, for example `scholarchain.er.review`. It is deterministic, built from a resolution run's output directory and the curated index.
   - **Strata:** kind; path and outcome; score band; the hard-case strata as the parent order lists them.
   - **Size:** a target of 300, with documented quotas per stratum. Sampling uses the sha256 of `(queue version, candidate ID)`. Never sample on labels.
   - **Split:** frozen at generation by a candidate-ID hash, about 30% dev and 70% test, and recorded per item.
   - **Blinding:** no score, outcome, path, state or confidence in any queue row.
   - **Evidence for a human,** per side:
     - names as written, source, record ID;
     - public URL patterns (`https://dblp.org/rec/<key>`, `https://doi.org/<doi>`, `https://openalex.org/<id>`, the ORCID page);
     - title, year, venue, coauthors, affiliations, identifiers;
     - for mention pairs, the mention's work and author position.

     **Keep raw ORCID personal information out of committed files:** the generator writes queue files only to a given output directory, and no real queue is committed in this order.
   - **Traceability:** the `mc1:` ID and both source records.
   - **Outputs:** `queue.jsonl` (canonical) and `queue.csv` (UTF-8, quoted), plus a queue manifest with sha256s.
   - A small runner, for example `scholarchain.er.review.QueueRun`, with documented exit codes.
3. **Labeling protocol** (parent deliverable 2): `LABELING.md` beside the queue location, for example `src/test/resources/gold-set/queue/LABELING.md`.
   - Outcomes: MATCH, NON_MATCH and UNSURE, with precise definitions for researcher identity and for work identity.
   - **Preprint versus published version:** write a proposed rule, clearly marked **PROPOSED, PENDING HUMAN DECISION**. Do not block on it.
   - Allowed evidence; what to record (item ID, label, labeler initials, date, note); labels go into `gold-set/labels/` and are written by the human only; UNSURE handling.
   - **The empty template:** the generator emits `labels-template.csv` (headers plus item IDs, with the label column blank) into its output directory. Commit no template with real item IDs.
4. **Tests** (at least 20 new):
   - quotas and determinism;
   - the split is stable and independent of labels;
   - blinding: no forbidden fields in rows (scan the keys);
   - traceability;
   - the hard-case strata on synthetic data;
   - the CSV round trip with commas, quotes, newlines and non-ASCII (use a code-point helper);
   - the template has a blank label column;
   - the generator never writes under any `labels` path;
   - the runner's exit codes;
   - plus the O20 tests.
5. **ER.md:** a new §15 covering the queue design, strata and quotas, the split, blinding, the evidence fields and the protocol summary.

## Report

The §7 report contract, plus:
- the strata and quota table;
- the protocol summary, including the proposed preprint rule;
- an item table with test names;
- the `entityResolution/test` result line;
- the timing.
