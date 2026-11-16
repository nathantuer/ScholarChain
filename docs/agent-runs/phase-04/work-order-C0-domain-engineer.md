# Work order C0: domain-engineer, G2 contract follow-ups and the additive DBLP work-attributes record

**Status: APPROVED by the human on 2026-11-08 and dispatched.** Human decisions:
- DBLP venue IDs stay out: no new venue ID formula without separate approval.
- DBLP `www` person records stay deferred (X2).
- Budget: 90 minutes, hard.
- P4-l (the new record) is implemented as a proposed additive contract and **stays awaiting the human's explicit sign-off**. Do not mark it approved anywhere.

**Owner:** domain-engineer. You are the only editing agent running (§8.3). **Wall-clock budget: 90 minutes, hard.** At the budget, stop and return `STATUS: FAILED` or `BLOCKED-ON` with what is done and what is not.

**Authority:** `docs/agent-runs/phase-04/decision-register.md` (G2 table and "G2 follow-up work"); `B-status-and-verification.md` ("What remains broken or open", item 1); README Phase 4 job 1 ("Extract DBLP key, title, author sequence, year, venue fields, ee links, URLs, and record type").

Every path you write is under `modules/core/**`.

## Task 1: G2-5(b), correct the S3A colon wording (text only)

The human approved the layout on the condition: "Correct the claim that S3A categorically forbids colons in object keys; retain the approved colon-free path convention for interoperability."

- In `CONTRACTS.md` §6.2 "Reconciliation" (around :786-787), the phrase "a run ID `run1:<uuid>` contains `:`, which S3a forbids in a segment" can be read as a claim about the S3A filesystem or S3 object keys.
- Reword it, and any similar wording you find in `CONTRACTS.md`, §8 (:986-988) or the `CuratedLayout.scala` Scaladoc:
  - S3 object keys may contain `:`;
  - the colon-free rule is a ScholarChain convention, shared contract S3a plus the §6.2 renderer, kept for interoperability (Hadoop `Path` parsing, partition discovery, tooling);
  - it is not a storage-system prohibition.
- **No behaviour change.** Renderer, validators and tests stay as they are.

## Task 2: mark CONTRACTS.md §10.2 with the human's G2 decisions (text only)

For each item P4-a to P4-k, record the decision from the decision register's G2 table, dated 2026-11-08:

| Item | Record as |
|---|---|
| P4-a, b, c, d, f, h, i | Approved |
| P4-e | Approved with conditions: (a) G2-5a is open, for hadoop-engineer; (b) G2-5b is done in Task 1 |
| P4-g | Abstract-reference format approved (G2-7a). Wiring the syntax check into the accepted v1 `WorkRecord` validator is **rejected** (G2-7b): it stays unwired, and that validator must not be tightened. |
| P4-j | Approved (G2-10, G2-11) |
| P4-k | Option C approved (G2-12): a documentation-only verification is pending; the identifiers stay unsupported until there is evidence |

Also:
- Update the "proposed, awaiting human sign-off" markers in the headings of the approved sections (§2.2, §2.3, §4.5, §5.3–§5.6, §6.1, §6.2, §7.1, §8.1) to say "approved 2026-11-08 (G2)".
- Rename `vectors-p4-proposed.json` only if no test or document depends on the name; otherwise leave it and say why.
- Add a change-log entry in §11.

**Do not change** any formula, field, wire value or validation rule.

## Task 3: additive record for DBLP job 1 fields (new proposed contract)

Hadoop job 1 parses DBLP fields that no core record can carry (`B-status-and-verification.md`; `modules/hadoop/HADOOP.md`:92-94):
- the `ee` links beyond the first DOI and arXiv ID;
- `url`;
- the record type;
- `journal`/`booktitle` text;
- `crossref`;
- `publtype`;
- `mdate`.

Add **one additive, versioned, pre-entity-resolution record** that carries these source attributes for a work, in the style of §5.3. Working name `SourceWorkAttributes`; final name is your choice.

- **Key:** the existing `sourceWorkId` (`sw1:`). Also carry `source`, `sourceRecordId` (§2.1 normal form), `workId`, `schemaVersion` and `provenance` (source-record provenance, §5.1).
- **No new stable-ID formula, and no change to any existing formula.**
- **Fields:**
  - `recordType`: the source's own record element, as a string, not an enum;
  - `links`: all `ee` values in document order, unmodified apart from trimming; or an ordered list of `{kind, value}` if you can justify the kind rule;
  - `url`;
  - `venueText`: the journal or booktitle as given;
  - `crossrefKey`: in its §2.1 normal form if it is a DBLP key, otherwise as given;
  - `publtype` and `sourceModified` (`mdate`): optional.

  Keep the record source-generic where that costs nothing. Do not add fields no current source supplies.
- **Validation (§7.1 style):**
  - `sw1:` consistent with `source` and `sourceRecordId`;
  - non-empty `recordType`;
  - link values non-empty, with no whitespace;
  - no abstract text or other copyrighted text fields.
- **Contract artifacts:**
  - field set in `field-sets.json`;
  - a frozen positive example and at least two negative examples under `contracts/v1/`;
  - a layout record type (for example `source-work-attributes`) in `CuratedLayout` as a source-normalized type;
  - JSON round trip and validator tests;
  - a §5.3 table row, and a new §10.2 item **P4-l** marked "proposed, awaiting human sign-off".
- **Leave unchanged:**
  - `WorkRecord` and every other accepted v1 record or validator (G2-7b);
  - `venueId` stays null for DBLP.
- **Out of scope:**
  - **no rule deriving `vn1:dblp:<venue key>`**: deriving a venue key would be a new identity rule, so leave it for a separate human decision;
  - **no record for DBLP `www`/`homepages` person records**: deferred X2, needed by package D;
  - hadoop's use of the record: a later hadoop-engineer task.

## Optional (non-blocking, only if within budget)

Make `PairConsolidation.mergeProvenance` public, unchanged, with a test, so hadoop can drop its copy. Skip it if there is any doubt.

## Constraints

- Every write is under `modules/core/**`; anything else is BLOCKED-ON its owner.
- Changes are additive; no breaking change and no accepted-semantics change.
- No Semantic Scholar work. That is G2-12, for dataset-engineer first.
- Do not stage, commit or push. Use no destructive git command, no network and no AWS.
- If the guard or a permission rule blocks a command, report it verbatim. Do not rephrase, split or script around it.

## Validate

- Run `sbt -batch check > <log> 2>&1; echo "sbt exit=$?"`. Report the exit code, the test counts per module, Python, and the `markTestRun` `inputs-sha256` line.
- Report `git diff --stat` and the list of new files.

## Report

Use the `docs/agents.md` §7 contract, plus:
- a short table of each `CONTRACTS.md` section changed;
- the new record's fields;
- confirmation that no existing formula, field or validator changed;
- the downstream modules affected (hadoop, later).
