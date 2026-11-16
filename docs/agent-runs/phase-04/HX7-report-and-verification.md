# HX7 (hadoop-engineer): last R22 fixes and the DBLP blocking title key. Report and verification (2026-11-15)

**Agent status:** COMPLETE. About 26 of 60 min (13:05:40 to 13:31:16 CST). Edits with Edit or Write only, all under `modules/hadoop/**`; `tests/**` untouched.

One guard block, the B10 over-block: a read-only grep whose pattern had a dot before `*`. It was reported verbatim, not retried, and the Read tool was used instead.

## Items

| Item | Result | Test |
|---|---|---|
| F3-MINOR-1 (decision 2) | New `BlockingJob.titleKeyInput`. DBLP titles go through `DblpRecordParser.titleNormalizationInput` before core `titlePrefix`/`titleTokens`. OpenAlex and Crossref titles are unchanged. | BlockingSuite "HX7 (R22 F3-MINOR-1): DBLP title keys with escaped markup …": the keys equal those implied by `normalizedTitle` and differ from the old path, so a revert fails. A second test checks every committed DBLP sample. |
| F5-MINOR-1 | HADOOP.md: the manifest path reaches only `PipelineResult.manifestPath` and the driver's `manifest <path>` line, not `counters.json`. | doc |
| F2-MINOR-1 | The test writes a valid config, then asserts exit 1 and the exact malformed `--input` message. | HadoopDriverSuite "HX7 (R22 F2-MINOR-1) …" |
| F2-NIT-1 | A malformed `--started-at` exits 1. | HadoopDriverSuite |
| F2-NIT-2 | **Behaviour change:** a known option in a value position is now a usage error (exit 2). A legitimate value equal to an option name is refused. | HadoopDriverSuite, covering every option |
| F2-NIT-3 | Test for the job 4 mapper under refine with threshold 1. | MentionTeamsMapperSuite |
| F1-NIT-1, F3-NIT-1, F5-NIT-1, F5-NIT-2 | Comment and doc wording. | — |

## Output change (intended by decision 2)

**The orchestrator's earlier statement that no committed sample is affected was wrong.** The SYNTHETIC `dblp-phase4-split-stress.synthetic.xml` has 14 titles that contain escaped markup (`&lt;/article&gt; &lt;inproceedings …&gt;`).

Effect of the fix on those 14 works:
- They gain the key `title-token-v1:inproceedings`. The word was already in their `normalizedTitle`; the old path had stripped it from the keys as a tag.
- Pair occurrences rise from 22 689 to 22 780 (+91 = C(14,2)).
- **The candidate set is unchanged:** MM 1362, WW 2109.
- 91 WORK_WORK candidate records list one more block key, so their `blockKeyCount` changes.
- Some level-1 refine keys change.

Unchanged:
- Refine counters, rejects and refined-block count are the same as in HX5.
- The pinned test digests (DBLP, old policies, refine) still pass, because their fixtures contain no such title.

Determinism: 614 files, 610 byte-identical. The other 4 differ only in the root path. Archived as `hx7-acceptance-summary.txt` (47 lines, sha256 `e8ba1fd6…dc778`).

## Agent's test results

- Full check **exit 0**: sbt 538 s, wall clock 549 s.
- tests 34, hadoop 257, core 384.
- markTestRun `inputs-sha256=bb23f44d950b9fffb084198d9754fad6066866740f281d2fd6e6b46019e521c6 over 313 relevant files`.

## Orchestrator verification (§8.2)

- **Before the check:**
  - The timer was stopped and no sbt or java process was running.
  - No change outside `modules/hadoop`, `modules/core`, `datasets`, `docs/agent-runs` and the TE1b `tests/…/hadoop/` directory.
  - No file under `modules/core`, `datasets` or `tests/src` is newer than the HX7 work order.
- **Check:** `caffeinate -i sbt -batch check > scratchpad/orch-check-hx7.log 2>&1` gave **exit 0**, finishing 13:41:42 CST (sbt 548 s, wall clock 562 s).
- **Counts:** Python 360, tests 34, hadoop 257, core 384.
- **Hash:** markTestRun `inputs-sha256=bb23f44d950b9fffb084198d9754fad6066866740f281d2fd6e6b46019e521c6 over 313 relevant files`, equal to the agent's.
- **Runtime:** 38 s of margin left under the 600 s working target.
- **Result:** HX7 accepted as verified COMPLETE, pending the final confirmation (R23).
