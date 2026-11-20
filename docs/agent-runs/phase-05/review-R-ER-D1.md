# Review R-ER-D1 (code-reviewer, read-only, offline scope), 2026-11-17

**Verdict: REQUEST-CHANGES.** 0 BLOCKER, 1 MAJOR, 5 MINOR, 5 NIT. This is an AI verdict, not human acceptance. The reviewer ran nothing and relied on the orchestrator's check (exit 0, ER 317, `a19bf218…54e8`).

## Deliverables

| Deliverable | Result |
|---|---|
| 1. Request and prompt | Met, with gaps MINOR-2 and MINOR-3 |
| 2. Schema and validator | Partly met (MAJOR-1) |
| 3. Mapping and O8 | Met. O8 is safe. LLM_O8_REFUSED fires for all 3 AUTHORITATIVE_DIFFERENT codes. See MINOR-1. |
| 4. ER.md | Met (NIT-1) |
| Scope | Met: no wiring, no network or dependency. The invariants rest on the orchestrator's path check. |
| Tests | 28 |

## Findings (owner: entity-resolution-engineer)

- **MAJOR-1: escaped duplicate keys bypass the duplicate-key check** (`Adjudication.scala:136-143,178`).
  - A key spelled with an escape sequence for `decision` differs as raw text from a plain `decision`. ujson decodes both to the same key and keeps the last value, so `{"decision":"REJECT",…,<escaped>"decision":"ACCEPT"}` validates as ACCEPT.
  - Fix: decode keys before comparing, or use a ujson visitor.
  - Tests needed: an escaped duplicate, a nested duplicate (state the rule), an escaped quote in a key, and whitespace around the colon.
- **MINOR-1: an O8 refusal on ACCEPT skips the other eligibility checks** (`:382-384`). A non-eligible, final or already-adjudicated prior returns UNRESOLVED instead of a Left, which hides routing bugs. Check those conditions first.
- **MINOR-2: truncation.**
  - `take(500)` can split a surrogate pair. `getBytes(UTF_8)` then maps the lone surrogate to `?`, so different inputs can hash the same.
  - There is no truncation marker, and the caps are in no versioned policy.
  - No test exercises either cap.
- **MINOR-3: look-alike characters pass through.** Delimiter look-alikes, bidi overrides, zero-width characters and U+2028/2029 reach the model verbatim. The block cannot be closed structurally, but these should be escaped.
- **MINOR-4: tests weaker than their names.**
  - the injection test compares only 30 characters;
  - NaN, Infinity, `1e999`, `-0`, a BOM and escaped duplicates are untested;
  - schema sync does not check the bounds;
  - the O8 test uses a prior shape the pipeline never produces, with no REJECT or ABSTAIN case.
- **MINOR-5: LLM-decision provenance.** The record cites no template sha256, no request or response hash, and no prior decision (CLAUDE.md rule 6).

### NIT

- **NIT-1:** the escapes were lost from the text at ER.md:1358.
- **NIT-2:** normalise `-0` to `0.0`.
- **NIT-3:** error messages echo up to 16 KiB of the model's answer; bound them.
- **NIT-4:** template delimiters are not checked to appear exactly once.
- **NIT-5:**
  - `toDecision` does not check the response's field names against this request;
  - a possible `fromProduct` bypass of the validator, unverified.

## Policy questions for the human

- **P1:** md1 reuse. The UNRESOLVED prior and its LLM replacement share an md1, and so do different modes, models or answers under one run ID. Accept replacement semantics with a persist-one rule, or put modelVersion or a hash into the ID or provenance? Interim answer: O15.
- **P2:** an O8-refused decision keeps the model's confidence and carries LLM_ACCEPT.
- **P3:** the 16-code vocabulary, and the 500 and 50 caps.
- **P4:** whether soft-capped pairs may be sent.
