# Work order CP: domain-engineer, Package C contract-gap analysis (proposal only)

**Writes nothing in the repository** (§8.3 rule 1: this work order states that it writes nothing, so it may run beside the read-only R3 review). You may write only under your session scratchpad. No Edit or Write under the repository. **Budget: 45 minutes.**

## Goal

Package C implements README Phase 4 **jobs 2 and 3** (README numbering, not the pipeline's internal stages `mention-teams`/`mention-pairs`):

- Job 2, external source normalization: one normalizer per selected dataset (OpenAlex works, Crossref works, ORCID record summaries; see `datasets/dataset-manifest.yaml`, `datasets/schemas/*.md`, `datasets/schemas/phase4-fixtures.md`); map source fields into shared contracts without losing source-specific IDs; preserve author identifiers, affiliations, topic identifiers, abstracts (by reference, P4-5) and work identifiers when available; malformed and unsupported records to versioned reject outputs.
- Job 3, exact identifier extraction and join preparation: normalize DOI, arXiv, ORCID, OpenAlex, Semantic Scholar (unsupported, P4-k), and other selected identifiers; emit **exact-identifier keys** and **duplicate or conflict counters**.

Decide, for each output these jobs need, whether an **approved** core contract already covers it (`modules/core/CONTRACTS.md`, the Scala records), or whether a **new or changed contract** is needed.

Preliminary orchestrator reading, to confirm or refute with evidence:
1. Covered: OpenAlex/Crossref `WorkRecord` + `AuthorMention` (with `institutionIds`, `sourceAuthorIds`), `Venue`, `Institution`, `Topic`, `abstractTextRef` (§5.4), `UnsupportedIdentifier` (§5.6), hadoop-owned rejects.
2. Possibly not covered: (a) the job 3 exact-identifier key output consumed by Phase 5 (entity resolution) and its conflict output; (b) ORCID record summaries (a person profile with name, employments and claimed work identifiers; `CanonicalResearcher` is post-resolution); (c) work-topic links (`WorkRecord` has no topic field); (d) OpenAlex work/author IDs and Crossref/ORCID identifiers that `WorkRecord`/`AuthorMention` have no field for (does `sourceRecordId` / `sourceAuthorIds` suffice?); (e) the curated layout record types for any new record (§6.2); (f) ID formulas: which new records need a stable ID, and whether any new formula is unavoidable.

## Constraints

Additive only: no change to approved stable-ID formulas, accepted v1 semantics, the `WorkRecord` validator (G2-7b), or frozen fixtures. Semantic Scholar stays unsupported (P4-k). Prefer designs that need **no new stable-ID formula** (reuse `sw1:`, `src1:` and existing kinds, or keyed hadoop-owned working outputs) where that is sound. Ownership: hadoop owns job logic and source-label-to-namespace mappings (§5.6); core owns shared records.

## Output

1. A table: job 2/3 output → covered by (section, record) or gap.
2. For each gap: the minimal additive contract proposal (record name, key, fields, validation rules, layout record type, file key, whether a new ID formula is needed and its exact text), with alternatives and your recommendation. Mark each as needing human sign-off.
3. What Package C can implement now with **no** new contract (so hadoop-engineer can start it while the human decides).
4. The `docs/agents.md` §7 report contract.
