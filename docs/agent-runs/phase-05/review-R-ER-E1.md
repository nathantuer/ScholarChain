# Review R-ER-E1 (code-reviewer, read-only, synthetic scope), 2026-11-17

**Verdict: REQUEST-CHANGES.** 0 BLOCKER, 1 MAJOR, 5 MINOR, 10 NIT. This is an AI verdict, not human acceptance. The reviewer ran nothing and relied on the orchestrator's check (exit 0, ER 477, `5fa3dbc4…6694`).

## Verified

- **No labels:** no label was created or written, and no `labels` path exists.
- **Privacy:** no queue, strata, template or manifest file is in the repository. Fixture names are invented, and the ORCID used is ORCID's public example iD.
- **Split:** independent of decisions and labels, stable, and 30/70.
- **Sampling:** deterministic and label-free; the quotas sum to 300; shortfalls go to fill.
- **Blinding:** the direct fields are clean.
- **CSV:** RFC 4180 quoting, UTF-8, CRLF, and a round trip.
- **Evidence:** traceability and URL patterns are correct.
- **LABELING.md:** precise, the preprint rule is marked PROPOSED, and it is consistent with H13.
- **O20:** NIT-A, D, E, F and Q3 are done.
- **Tests:** 35 new.

## Findings (owner: entity-resolution-engineer)

- **MAJOR-1: the item ID and the order leak the stratum size, which correlates with outcome.**
  - `itemIdOf` uses the same `sampleHash` that selects items, and items are sorted by item ID (`ReviewQueue.scala:96,245-251,270`). The start of the queue therefore comes mostly from plentiful strata, and the tail from scarce ones (exact, conflict, LLM).
  - ER.md:1895-1896 claims otherwise.
  - Fix: derive the item ID and the order from a separate hash.
- **MINOR-1: gaps in the labels-path refusal.**
  - The check uses the normalized path, but the write uses the raw one (`QueueRun.scala:97-101,167,207,226`). `<x>/labels/../q` would create `<x>/labels/`.
  - `ſ` (U+017F) is not case-folded.
- **MINOR-2: no CSV formula-injection guard** for cells that start with `= + - @`, a tab or a CR.
- **MINOR-3: weak input provenance.**
  - Only one part file is hashed, with a silent `absent` fallback.
  - No resolution run ID is recorded, and the run is not checked against `--hadoop-run`.
  - A wrong pairing turns everything into fill and still exits 0.
  - Absolute paths are stored in the manifest.
- **MINOR-4: at least 200 test items is not guaranteed.** The test count is Binomial(300, 0.7), and about 10% of candidate sets give fewer than 200. There is no warning.
- **MINOR-5: NIT-B is partly done, and the test name overstates it** (`Wiring:866`).

### NITs

1. `strata.jsonl` and the manifest sit beside the labeler's files.
2. DOIs are not percent-encoded.
3. The mention position has no team size, and "1-based" is not stated.
4. The write is not atomic.
5. Decisions are joined by pair, and duplicates are dropped silently.
6. `Csv.parse` is lenient.
7. LABELING.md:33-34 wording.
8. The `AdjudicationSettings` doc rule 6.
9. Work sides keep their authors in `namesAsWritten`, and `coauthors` is empty.
10. ER-E2 should recompute the split from the candidate ID.

## Policy questions for the human

Interim answers are in O21.

1. Should the strata and the manifest be separated physically from the labeler's files?
2. Should the labeler see `split`?
3. Should the target be about 340-350, or the split adjusted, so that at least 200 non-UNSURE test labels is likely?
4. ER-E2 must report per-stratum or inclusion-weighted estimates, not pooled ones. Confirm.
5. Accept NIT-B as partial, or require a fault-injection seam?
6. The preprint rule.
7. DBLP-suffix circularity: is the LABELING.md wording enough?
