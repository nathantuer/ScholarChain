# Work order ER-J1: entity-resolution-engineer, optional ```json fence in adjudication responses (offline only)

**Authority:** H28 (decision-register.md, 2026-11-20).

**No AWS, credentials, network or live calls.** Owner: entity-resolution-engineer, the only editing agent running.

## Problem

Six live Claude Haiku 4.5 responses through Bedrock were all marked INVALID. In each, valid JSON was wrapped in a Markdown fence: ```json, a newline, the JSON, a newline, ```.

- `AdjudicationRun.scala` `send` (about line 973) strips the fence ad hoc before it validates.
- `AdjudicationCache.record` (about line 313) and `lookupValid` validate the raw text through `AdjudicationResponse.validate`. That validator rejects fences: `Adjudication.scala` about line 284, ER.md §14.3 about line 1555, and the test `AdjudicationSuite.scala:260`.

So the paths disagree:
- `record` writes INVALID while the run proceeds as if the response were valid;
- replay would refuse;
- the existing stripping also accepts forms beyond one exact fence.

**Note:** `AdjudicationRun.scala` (2026-11-20 15:21 CST) and `BedrockAdjudicator.scala` (11:57) were edited outside any work order after the last reviewed state. Do not revert them wholesale. Report what you find in them that is related to this issue.

## Item (one fix, in one place)

1. **In `AdjudicationResponse.validate`** (`Adjudication.scala`), the single shared validator:
   - Keep the length check and the UTF-16 check on the raw text, as now.
   - After `jsonTrim`, if the text has exactly the form `` ```json `` + (`\n` or `\r\n`) + body + (`\n` or `\r\n`) + `` ``` ``, validate `jsonTrim(body)` instead. Otherwise validate the trimmed text as now.
   - Every existing check runs unchanged on the result: single object, no prose, keys, vocabulary, duplicate keys, pair IDs, and so on.
   - Accept nothing else: no other info string (a bare ```, ```JSON, ```javascript), no prose inside or outside the fence, no second fence, no unclosed fence, no fence inside the body, no tilde fences.
2. **Remove the ad-hoc `cleaned` stripping** in `AdjudicationRun.send`, so that send, `record`, `lookupValid` and replay all call the same validator on the same raw text.
3. **Preserve:**
   - `rawResponse` stores the original text, including the fence.
   - `responseSha256` is the sha256 of the raw text.
   - The cache entry keys, provenance fields, the attempt journal, `Format`, the prompt version and the policy version are unchanged. Do not bump versions; if a test pins a version, report it.
   - Existing INVALID cache entries stay as they are. The cache is append-only; never rewrite or re-grade an existing record or file.
4. **ER.md §14.3:** amend the "no Markdown fences" sentence to say exactly what item 1 accepts, citing H28. No other doc edits.

## Tests (regression)

- **Accepted:** a fenced valid answer, with LF and with CRLF.
- **Invalid:**
  - a fenced answer with malformed JSON;
  - fenced JSON that fails the schema (an extra key);
  - prose before or after the fence;
  - a bare ``` fence;
  - ```JSON;
  - an unclosed fence;
  - two fences;
  - a fence with no newline after the info string.
- **Replace** the old test at `AdjudicationSuite.scala:260` so that prose still fails, and so does every fence form except the accepted one.
- **Cache:**
  - `record` of a fenced valid response writes VALID, with `rawResponse` equal to the fenced text and `responseSha256` equal to the sha256 of the fenced text;
  - `lookupValid` returns that raw text;
  - a fenced malformed response is recorded INVALID and is never returned.
- **Replay consistency:** a live (fake-billable test adjudicator) run on a fenced response and a replay of the same cache give the same decision. The live run counts 0 `invalidResponses` and no retry.

## Rules

- **No labels.** Never open, read, print or write anything under `gold-set/labels/`, or anything in the private queue root or in any real cache, provenance or journal directory. Tests use temporary directories only.
- **Writes:** only `modules/entity-resolution/**`, with the Edit or Write tools. Change nothing else: stable IDs, thresholds, the policy, the queue, the cluster stage, prompts, or the request format.
- **Budget: 30 minutes of editing, hard.** Run `date` at the start and after every 3 edits.
- **Validation:** `sbt -batch "entityResolution/test" > <scratchpad>/er-j1-test.log 2>&1; echo "sbt exit=$?"`, at most twice. No full check; the orchestrator runs it.
- **Off limits:** core; build; staging or committing; `pkill`; `timeout`.
- **Guard blocks:** report them verbatim and never retry.
- **Scratchpad:** `<scratchpad>`

## Report

The §7 contract, plus:
- the exact accepted fence grammar;
- the test names;
- the test result line;
- what you found in the uncontrolled 2026-11-20 edits to `AdjudicationRun.scala` and `BedrockAdjudicator.scala`, as file:line facts with no changes beyond item 2;
- every `date` reading.
