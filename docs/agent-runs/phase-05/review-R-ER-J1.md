# Review R-ER-J1 (code-reviewer, read-only), 2026-11-20

Archived by the orchestrator from the reviewer's hand-back. This is an AI verdict, not human acceptance.

**Verdict: REQUEST-CHANGES.** The H28 fence fix itself passes every check, and the reviewer would approve it alone. The two MAJOR findings are in the uncontrolled 2026-11-20 edits to `BedrockAdjudicator.scala`, not in ER-J1.

The reviewer relied on the orchestrator's check: exit 0, ER 641, marker `eb4e04d4…1cbdce`.

## H28 fix: passed

- **The grammar is exact** (`Adjudication.scala:266-304`):
  - the length check runs first, on the raw text;
  - then `unfence(jsonTrim(raw))`: "```json" + LF or CRLF … LF or CRLF + "```";
  - an overlap guard;
  - a body containing "```" is rejected.

  Every other form fails the single-object check. All strict checks run on the body. The UTF-16 check runs on the raw text, `rawSha256 = sha256Hex(raw)`, and provenance is consistent (:369, :841).
- **One validator on every path:** `record` :320, `lookupValid` :361-369, the cache-hit path :921, and replay (`ReplayAdjudicator` :96-100, then send :973). The ad-hoc stripping is gone.
- **Append-only:** the cache is never rewritten (:291, :265).
- **An INVALID entry, then a VALID one with the same key and sha256, is safe.** The refusal fires only on an existing VALID entry with a different sha, and `lookupValid` filters to VALID only. Untested (m1).
- **ER.md §14.3 (:1554-1563)** matches the code.
- **Tests are adequate**, apart from m1 and m2.
- **Live-call bounds are intact in the current code:** `maxRetries(0)`; a single invalid-answer retry; the journal is written before each send; the fake-run refusal; the cumulative cap. The 15:21 diff could not be inspected.

## Findings

- **M1 (MAJOR).** `BedrockAdjudicator.scala:57`: `System.err.println(s"DEBUG: ${e.getMessage}")` runs on every transport exception.
  - It contradicts the comment at :55 and ER.md:2029 ("never service text").
  - Bedrock validation errors can echo request content (researcher names, titles, coauthors). SDK credential or signing errors may name profiles and paths.
  - **Fix:** delete the line, or log only the exception class and the HTTP status.
- **M2 (MAJOR).** An unreviewed backend switch from `BedrockMantleBackend` to `BedrockBackend` (`BedrockAdjudicator.scala:9, 191-195`). It departs from DP3-B (`work-order-DP3-B-build-engineer.md:15`).
  - **Stale docs:** the Scaladoc at :169-175 and ER.md:2010 still say Mantle.
  - **Not covered offline:** no test exercises `live()`.
  - **Unverified:** whether `BedrockBackend$Builder` prefers `AWS_BEARER_TOKEN_BEDROCK` (`BuildPolicy.scala:163-164`) over the explicit `DefaultCredentialsProvider`.
  - **Fix:**
    1. The human ratifies the switch or orders a revert.
    2. The engineer updates the Scaladoc and ER.md.
    3. The bearer-token behaviour is recorded, or the variable is required to be unset for live runs.
- **m1 (MINOR).** No regression test for an INVALID entry followed by a VALID one at the same key and sha256.
- **m2 (MINOR).** The live-then-replay test does not assert that the provenance `responseSha256` equals the sha256 of the fenced text and equals the cache entry's hash.

## Other notes

- The six old INVALID entries count toward the cumulative 40-call cap. Re-running those pairs uses more of the budget.
- The human should check any stderr captured from the live run for leaked service text before archiving it.

## Orchestrator disposition

ER-J1 (the H28 fix) is technically sound. m1 and m2 are small test additions. M1 and M2 come from edits outside any work order, and fixing them needs the human's decision: H28 authorized only the fence fix. No repair is dispatched yet.
