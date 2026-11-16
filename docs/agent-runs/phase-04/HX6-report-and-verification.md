# HX6 (hadoop-engineer): DBLP title normalization defects D1 and D2. Report and verification (2026-11-15)

**Agent status:** COMPLETE.
- Time: about 15 of 75 min (11:12:54 to 11:27:22 CST).
- Edits: Edit/Write only, all under `modules/hadoop/**`. `tests/**` was not touched.
- No guard block.

## Root cause

`DblpRecordParser` built `normalizedTitle` from the raw inner XML of `<title>` (a regex), passed through core `title-norm-v1`. That rule removes only element tags, so CDATA wrappers and comment/PI text survived as words. The regex could also cut a title at a `</title>` inside a comment or a CDATA section. The stored `title` came from StAX text events and was correct.

## Fix

- `normalizedTitle = TextNormalization.title(titleNormalizationInput(titleText))`.
- The helper escapes only `&`, `<` and `>` in the decoded StAX text. As a result:
  - entities are decoded exactly once;
  - CDATA content is kept as text without its wrapper;
  - comments and PIs are dropped;
  - `normalizedTitle` is the normalization of the stored `title`.
- `titleXml` and the regex are removed; nothing else referenced them.
- No core change is needed.
- Other fields (author names, editors, journal, booktitle, ee, url, crossref) already used StAX text and did not have the defect. They are tested anyway.

## Files

- Created: test `HX6TitleSuite.scala` (8 tests).
- Modified: `dblp/DblpRecordParser.scala`; the HADOOP.md DBLP title bullet.

## Sample impact

None. No parsed field in a committed DBLP sample contains CDATA, a comment or a PI; the only ones found are document-level comments outside every record. Test 8 compares the new and old normalized titles for every titled record in every committed DBLP sample (more than 100): all are equal. The pinned DBLP and old-policy digests still pass, so no rerun was needed.

## Agent's test results

- `tests/testOnly …HadoopAdversarialSuite`: 18/18 pass.
- Full `sbt -batch check`: **exit 0** (sbt 551 s; wall clock 562 s, under the 600 s working target).
  - hadoop 252, core 384, tests 34.
  - markTestRun `inputs-sha256=54b0ae1d22a528f5d3656672547c79fd01f2b493db0b47c00e94ec0dc0248e62 over 313 relevant files`.

## Orchestrator verification (§8.2)

- **Pre-check state:**
  - Timer stopped; no sbt or java process running.
  - No change outside `modules/hadoop`, `modules/core`, `datasets`, `docs/agent-runs` and the new TE1b `tests/…/hadoop/` directory.
  - No non-build file under `modules/core` or `datasets` is newer than HX5.
  - No file under `tests/src` is newer than the HX6 work order, so HX6 did not touch tests.
- **Check:** `caffeinate -i sbt -batch check > scratchpad/orch-check-hx6.log 2>&1` gave **exit 0**, observed 11:27:54 to 11:36:25 CST (sbt 501 s, wall clock 510 s).
- **Counts:** Python 360, core 384, tests 34 (including the 18 TE1b adversarial tests, D1 and D2 now passing), hadoop 252.
- **Hash:** markTestRun `inputs-sha256=54b0ae1d22a528f5d3656672547c79fd01f2b493db0b47c00e94ec0dc0248e62 over 313 relevant files`, equal to the agent's hash.
- **Result:** HX6 is accepted as verified COMPLETE. The TE1b BLOCKED-ON is resolved: all adversarial tests pass. Pending R22 (`work-order-R22-final-confirmation.md`).
