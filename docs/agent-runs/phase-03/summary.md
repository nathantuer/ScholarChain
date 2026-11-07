# Phase 3 summary (orchestrator; final, 2026-11-06)

**Status: technically ready for human acceptance. Phase 3 is NOT accepted.**
- Final verification passes (`verification-integrated-06.md`): 193 Scala tests, 238 Python tests and manifest validation.
- The final independent review is APPROVE with no blockers (`review-report-06.md`).
- The human's decisions are open (`human-gate.md` §4). Nothing is staged, committed or pushed.
- Handoff: `morning-handoff.md`.

## 1. Files (167 untracked + 2 modified, against HEAD `7207c1e`)

- **Modified (build-engineer):** `build.sbt` (Typesafe Config on `core`), `project/Versions.scala` (`typesafeConfig = "1.4.9"`). 6 insertions, 1 deletion.
- **dataset-engineer, 66 files:**
  - `datasets/dataset-manifest.yaml`;
  - `datasets/scripts/{dslib,parsers,fetch_sample,make_synthetic_samples,make_evidence,validate_manifest}.py`;
  - `datasets/schemas/{dblp,openalex,crossref,orcid}.md`;
  - `datasets/tests/{support,test_manifest,test_fetch,test_samples,test_evidence,test_hardening}.py`;
  - 23 sample files: 4 real samples with sidecars, synthetic ORCID and DBLP person records, and one malformed fixture per source;
  - 26 evidence records: 21 from 2026-11-05 and 5 from 2026-11-06.
- **domain-engineer, 58 files:**
  - `modules/core/CONTRACTS.md` and `reference.conf`;
  - 12 main Scala sources and 9 test suites and helpers;
  - `stable_id_vectors.py` and `vectors-v1.json`;
  - `local-example.conf`;
  - 21 positive and 10 negative frozen contracts, plus `field-sets.json`.
- **test-engineer, 4 files:** `tests/src/test/scala/scholarchain/tests/*.scala`.
- **orchestrator:** `docs/agent-runs/phase-03/**`.

## 2. Datasets (H = human-inspected and reported 2026-11-06; A = agent evidence; `h1-spot-check-worksheet.md`)

| Source | License | Snapshot | Size | Sample |
|---|---|---|---|---|
| DBLP | CC0 1.0, with ODC-BY 1.0 as secondary or alternative (H + A) | unresolved. Candidate `2026-11-01`, the November 2026 monthly release by DOI (H + A). 2026-09-14 is the collection page's date, not a snapshot date (H). The daily dump is distinct from the monthly releases (H) | daily dump 1,116,572,505 B (A) | real (head of the daily dump, `rolling-2026-11-05`), synthetic person records, malformed fixture |
| OpenAlex | CC0 1.0 (A only: LICENSE.txt, B1) | unresolved; latest release 2026-10-14 (H + A) | works: 464,765,485 records, `content_length` 675,298,563,638 bytes. All entities: 586,176,148 records, 755,513,952,946 bytes (H + A; the unit is bytes, and whether this is a compressed download size is not stated) | real (`api-2026-11-05`), malformed fixture |
| ORCID | CC0 1.0; community norms published; released at least annually (H + A) | unresolved; **no release date established** (H) | unresolved | synthetic only (D8), malformed fixture |
| Crossref | metadata mostly freely reusable; **some abstracts remain under publisher or author copyright** (H on the REST API page, B3; A on the license table, B2) | unresolved. 2026-03-17 is the article date, not a snapshot date (H) | 208 GB compressed, nearly 180 million records, JSON Lines (H + A) | real (`api-2026-11-05`), malformed fixture |

- API access is not bulk-download permission.
- Full retrieval stays disabled (D3), and no release is pinned (D5).

## 3. Records and schema versions

- All 21 records are at `schemaVersion` 1: Provenance, AuthorMention, WorkRecord, CanonicalResearcher, AuthorshipRecord, PublicationTeam, CoauthorPairCandidate, CoauthorEdge, ResearcherMetrics, Venue, Institution, Topic, MatchDecision, GraphNode, GraphEdge, EvidenceItem, EvidenceBundle, QueryPlan, AnswerClaim, AnswerResponse and RunManifest.
- Enums: SourceType, MatchOutcome, EvidenceType, CollaborationMetric, QueryOperation, VerificationStatus, GraphNodeType, GraphEdgeType, DocumentType and VenueType.
- Change policy (§9.1): any change to a record's field set needs a new schema version.

## 4. Stable IDs (CONTRACTS.md §3; proposed; D1 covers items 1-10, and D1a covers items 2, 8 and 11 as written now)

- **Encoding:** `H(tag; f…)` is SHA-256 over length-prefixed NFC UTF-8 fields, with a versioned domain tag; 64 hex characters, no truncation.
- **Work:** `w1:<doi|arxiv|dblp|openalex>:<id>`, or the fallback `wf1:`.
- **Researcher:** `r1:orcid:<iD>`, or `sr1:` anchored on a DBLP person PID, then an OpenAlex author ID, then a mention.
- **Edges and content:**
  - `ce1:`: canonical (A, B), the window and the policy;
  - `ch1:`: content chunks;
  - `ge1:`: graph edges;
  - `ev1:`: evidence; score, text and provenance are excluded.
- **Run:** `run1:<UUIDv4>`. Derived records use the snapshot label `run-<uuid>`.
- **`src1:dblp:<record key>`:** cites a DBLP person record, `homepages/<pid>`.
- **Round 4 (no ID change):**
  - The statement that a mention has no PID is scoped to the **bulk XML** (the DTD dated 2023-05-10 declares no `author/@pid`).
  - The **person-page export** carries `author/@pid` and is out of scope (X1).
  - **Exact-name equality is candidate name evidence**: not PID evidence, and not identity by itself.
  - Source-supplied PIDs are separated from PIDs attached by entity resolution, and the latter must cite `md1:` and a matching `src1:` (validated).
- Unchanged values: md1 `277e13c6…764c4a`, am1 `e5dcb26d…ea0889`, sr1 `acd8a317…284d8f`, au1 `8cb3a41f…fb863`.

## 5. Pair canonicalization

- Ordering is byte-wise UTF-8 on NFC forms; the canonical pair is (smaller, larger).
- A self-pair is rejected. Validation rejects a stored pair in the wrong order; it never swaps it.
- Consolidation is commutative, associative and idempotent.
- Undated works are excluded from windowed edges and counted.

## 6. Configuration

- HOCON through Typesafe Config 1.4.9.
- Precedence: an environment variable (explicit mapping, `SCHOLARCHAIN_…`), then the given file, then `reference.conf`.
- `reference.conf` sets only the config version, the run mode and the log level. The 17 deployment keys are required, and secret-like keys must be ARNs.

## 7. Representative frozen JSON

- `provenance.json`: DBLP, snapshot `2026-10-01`, `sourceRecordIds` `["conf/example/CarberryS24"]`.
- `coauthor-edge.json`: `ce1:0a376fff…9f24`, `r1:orcid:0000-0002-1825-0097` < `sr1:acd8a317…`; 2 works, 2023-2024, window 2020-2025.
- `match-decision.json`:
  - `dblpPersonNameExact`;
  - cites `am1:…` and `src1:dblp:homepages/00/0001`;
  - `ACCEPTED`/0.98, labelled an illustrative placeholder (D13).
- `canonical-researcher.json`: `nameVariants` `["Alex Sample"]`.
- All of these are synthetic.

## 8-9. Verification (`verification-integrated-06.md`)

| Command | Exit | Result |
|---|---|---|
| `python3 -B datasets/scripts/validate_manifest.py` | 0 | 4 selected, 5 candidates, 26/26 evidence, 11 human-inspected facts |
| `python3 -B -m unittest discover -s datasets/tests -v` | 0 | 238/238 |
| `sbt -batch check` | 0 | core 177/177, cross-module 16/16; `inputs-sha256=84582a94…f4b3` over 150 files |

## 10. Reviews

| Review | Verdict |
|---|---|
| 01 | REQUEST-CHANGES; fixed |
| 02 | BLOCKED-ON human; round 2 fixed |
| 03 | BLOCKED-ON human; D11 fixed (repair 03) |
| 04 | D11 repair APPROVE; acceptance records corrected |
| Audit 05 | the DBLP evidence called for rescoping, but no implementation defect and no ID change; round 4 (dispatches 17-20, two of them interrupted and recovered) closed findings 1-4 and 6-9 |
| **Final review 06** | **APPROVE, no blockers** |

## 11. Risks and open items

`human-gate.md` §4 (H1, D1, D1a, D13, Q10, X1-X3), §5 and §5a (F1-F10).
