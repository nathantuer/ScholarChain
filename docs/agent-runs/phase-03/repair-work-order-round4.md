# Repair round 4 work orders (after `audit-report-05.md`), Phase 3 dispatches 17-18, 2026-11-06

Context: the human's verified observations in `prompt-final-audit.md` §3-§4.
- (A) The bulk DTD `https://dblp.org/xml/dblp.dtd` (dated 2023-05-10) declares `author` attributes `aux`, `bibtex`, `orcid`, `label` and `type`, and **no `pid`**. Person records have a required `key`.
- (B) The person-page export `https://dblp.org/pid/00/1.xml` contains `<dblpperson name="Michael Ley" pid="00/1" n="32">`, `<person key="homepages/00/1" mdate="2026-08-17">` and `<author pid="00/1">Michael Ley</author>`, including inside publication records, and suffixed names such as `Alexander Weber 0001`.
- (C) Name equality and PID equality are different evidence; a shared name alone is not proof of identity; suffixes and alternate names must never be stripped or treated as equivalent. The evidence does **not** establish that every DBLP mention has a PID, or that none ever has one.

**Scope:** Phase 3 supports only the bulk `dblp.xml(.gz)`. Do **not** add parsing of person-page exports. No stable ID may change. Keep every existing protection. Do not begin Phase 4.

## Dispatch 17: domain-engineer (`modules/core/**` only)

1. **Finding 1, contract text.**
   - In CONTRACTS.md §3.6 (around lines 223-248), §5 AuthorMention and the `Records.scala:63-64` doc:
     - scope every "a mention carries no PID" statement to the supported bulk format, citing the DTD the human inspected (dated 2023-05-10, author attributes `aux`, `bibtex`, `orcid`, `label`, `type`, no `pid`);
     - name the person-page export (`https://dblp.org/pid/<pid>.xml`) as a PID-bearing format that is out of Phase 3 scope, and that needs a contract amendment to support;
     - restate exact-name equality (suffix included) as **candidate name evidence**: not PID evidence, and not by itself proof of identity. Whether it suffices to accept is Phase 5 policy and a human decision;
     - never strip suffixes or treat alternate names as equal;
     - remove or qualify the unverified claim that person entries "list a person's name variants".
   - Define two kinds of PID:
     - **source-supplied:** a `dblp-pid` under the source's own provenance;
     - **entity-resolution-attached:** a `dblp-pid` under SCHOLARCHAIN provenance citing the `md1:` decision and the `src1:` person record.
   - Update §10 item 11 and add a §11.4 note.
2. **Finding 2, the §7 rule.**
   - Keep the rule's behaviour.
   - Rewrite its message (`Validation.scala:568-570`) and scaladoc (`:557-561`). The new text says: the mention comes from the supported DBLP bulk XML, which supplies no author PID, so PID equality cannot be evidence for it; name equality is separate evidence; cite the person record as `src1:dblp:homepages/<pid>`.
   - Do not prescribe linking by exact name.
   - Update the pinned strings (`ContractSuite.scala:121-131`, `ValidationSuite.scala:479`) and the comments (`ContractSuite.scala:40`, `Samples.scala:101-102`). Keep the negative fixture.
3. **Finding 3, D11 example labelling (option b; no value change to `decision` or `confidence`).**
   - In CONTRACTS.md §3.6 (around 249-253) and the `Samples.scala:271-278` scaladoc, state that:
     - `ACCEPTED`/0.98 is an illustrative placeholder for a Phase 5 policy outcome, not a claim that name equality proves identity;
     - the linked mention's PID was attached by this name-based decision, not supplied by the source;
     - the canonical researcher's PID anchor names the person record (the PID is its key, which is source-backed), while the mention's membership in the cluster is name-based.
   - Changing the outcome itself is a human decision (D13); do not change it.
4. **Finding 6, cross-record citation check (additive validation).**
   - A record under SCHOLARCHAIN provenance that carries a `dblp-pid` (in `sourceAuthorIds`, `externalIds` or `identityAnchor`) must cite, in `provenance.sourceRecordIds`, an `md1:` ID and a `src1:dblp:homepages/<pid>` reference whose `dblpPidOfPersonRecord` equals that PID.
   - A mismatch, or a missing citation, is a validation error with a clear message.
   - Records under the source's own (DBLP) provenance are not affected; these are source-supplied.
   - Tests: the corrected fixtures pass; a mismatched `src1:` (for example `homepages/99/9999` with PID `00/0001`) fails; a missing `md1:` or `src1:` fails.
5. **Finding 7.** Drop the unsourced nameVariant "A. Sample" from `canonical-researcher.json` and `Samples.scala`, or, if dropping breaks a test's purpose, label it illustrative. `sr1:` must not change. Log it in §11.4.
6. **Deferred (record only, do not implement):** X1 (a format-aware §7 rule for PID-bearing formats), X2 (whether every `homepages/` record is a single person), X3 (candidate versus verified match states). Add them to CONTRACTS.md §10 or §11.4 as open items.

Run `sbt -batch core/scalafmtAll` and `sbt -batch check`. dataset-engineer runs in parallel: on a lock error or "inputs changed", wait and rerun once. Report per finding, list every changed frozen value, and state that no stable ID changed (or list any that did, and why).

## Dispatch 18: dataset-engineer (`datasets/**` only)

1. **Finding 4, schema note and manifest.**
   - Scope `datasets/schemas/dblp.md:38-40` and manifest `:238` and `:250` to the bulk XML, citing the DTD the human inspected (dated 2023-05-10; `aux`, `bibtex`, `orcid`, `label`, `type`; no `pid`).
   - Name the person-page export as a format that carries `author/@pid` and is out of Phase 3 scope.
   - Rewrite "The link is the exact name string" as what the bulk data offers: name-string equality is the only connection the bulk XML offers between a mention and a person record, and it is **candidate name evidence, not PID evidence and not identity by itself**.
   - Keep the non-equivalence of `Irene Cheng` and `Irene Cheng 0001`, and the note that aliases are unverified.
   - Update `datasets/tests/test_manifest.py:467-472` in the same change, to assert the bulk-XML scoping and that the note does not call name equality an identity link.
   - Optionally, list the full declared author attribute set at `dblp.md:14`.
2. **Finding 8.** Add a test pinning that `parsers.py` never emits an `author/@pid` from bulk input as a PID, or make the parser report such an attribute as undeclared under the DTD. Prefer the smaller change.
3. **Finding 9, manifest wording.**
   - `:111-112` and `:128`: restate 2026-09-14 as the collection or page publication date, which is not a snapshot or release date, and is never used as a label.
   - `:209`: add the DTD's own date, 2023-05-10, as reported by the human, beside the listing time, as a different kind of date.
   - `:776`: record that the Crossref REST API "no sign-up" statement was human-inspected.
4. **Human-inspected status in the manifest.**
   - For each fact the human inspected (`prompt-final-audit.md` §3-§4; mapping in `docs/agent-runs/phase-03/h1-spot-check-worksheet.md`, the rows labelled H), add a minimal annotation, for example `human_inspected: {on: "2026-11-06", reference: "docs/agent-runs/phase-03/h1-spot-check-worksheet.md#<row>"}`. Teach the validator to accept it, and test that.
   - Do **not** add it to facts the human did not inspect (B1 OpenAlex LICENSE.txt, B2 Crossref retrieve-metadata, and section C).
5. **Optional agent evidence (bounded; skip on failure).** Using the existing `make_evidence.py` method (size check first, a small hard cap, no email, account or key, read-only), try to create agent evidence records for:
   - `https://dblp.org/xml/dblp.dtd` (the `<!ATTLIST author` block);
   - `https://www.crossref.org/documentation/retrieve-metadata/rest-api/`;
   - optionally `https://dblp.org/pid/00/1.xml`, with an excerpt of `<person key="homepages/00/1"` and one `<author pid="00/1">` element only. It is a real person's public page, so keep the excerpt minimal.

   DBLP record pages previously returned a bot challenge (HTTP 202). If any request is refused or challenged, do not work around it: record it as "agent verification unavailable" and rely on the human's observation. Label new evidence as agent-retrieved on 2026-11-06.

Run the validator, the full Python suite and `sbt -batch check`. domain-engineer runs in parallel: on a lock error or "inputs changed", wait and rerun once. Report per finding, with exact counts and every external request.
