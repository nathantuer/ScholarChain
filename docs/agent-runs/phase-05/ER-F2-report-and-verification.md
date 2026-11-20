# ER-F2: real-data run and review queue, agent report and orchestrator verification, 2026-11-19

Assembled by the orchestrator. This is not human acceptance. No labels exist.

## Agent report (entity-resolution-engineer), summarized

- **STATUS: COMPLETE.** The run took 23:56:21–00:02:56 CST, about 6.5 minutes. No source code changed, and there were no guard blocks.
- **Input hashes.** HP5 run A's match-candidates part files are `2ba52a59…80cf64c0bf` and `f781b67a…3d57593e`. These agree with the HP5 report, and run B's files have the same hashes.
  - **Discrepancy:** the Hadoop run manifest holds no sha256, so the check rests on the abbreviated report values plus the agreement between runs A and B.
- **ResolveRun ×2** (`er-v1`, no adjudication settings, so no model calls): exit 0 both times, 58,578 decisions each.
  - No unmergeable collision.
  - **Determinism:** 14 of 15 files are byte-identical. `run-manifest.json` differs only in the output root and `startedAt`, and is equal once those are normalized.
  - **Pairwise `match-decisions`** sha256 `16391204…d5c3` is identical to ER-B2 runs a–d (NIT-3 comparison passes).
- **Merges (DP-5 b):** 1 researcher merge (`r1:orcid:0000-0001-6885-5185`, 2 clusters into 6 mentions) and 5 work merges (`w1:doi`). These are exactly the known collisions. 0 unmergeable.
- **Run facts:**

| Kind | ACCEPTED | REJECTED | UNRESOLVED | CONFLICT | Total |
|---|---|---|---|---|---|
| MENTION_MENTION, pairwise | 8,923 | 5,766 | 6,240 | 6 | 20,935 |
| MENTION_MENTION, after the cluster stage | 8,798 | 5,766 | 6,240 | 131 | 20,935 |
| WORK_WORK | 1,288 | 36,351 | 4 | 0 | 37,643 |

  - The cluster stage changed 125 ACCEPTED decisions to CONFLICT. The refusal reasons are ORCID 76, OPENALEX_A 72 and SAME_WORK 49, with some refusals carrying more than one reason.
  - The unresolved rate is 0.298 for researchers and 0.0001 for works.
  - The LLM band left unadjudicated holds 5,288 decisions (5,286 researcher and 2 work).
  - The output has 2,105 canonical researchers (6,178 mentions), and 1,421 source works resolved into 542 canonical work clusters (corrected per R-ER-F2 F-4).
- **Queue** (`gold-set/queue/hp5-run-a/{labeler,sealed}/`): 300 items, 209 test and 91 dev; about 211 researcher items and 89 work items. There are no warnings and no NOT EVALUABLE items.
  - Three hard strata filled. `hard:work-title-similar-doi-differs` reached 12 of 30, because only 12 such candidates exist.
  - The sparse work strata (conflict 0; deterministic 4, probabilistic-accepted 1, unresolved 2, llm-eligible 2) left 49 slots to fill. Fill drew 53 items from work|probabilistic-rejected, so that stratum totals 63 queue items.
  - Sealed `queue-manifest.json` sha256: `b12d7ac5bdcfdf4dce4c271146ec96aea0beda7e7f62e1c1d6660b701397e091`. The queue sha256 values are recorded in ER.md §15.8.
- **EvaluateRun** with an empty temporary labels directory: exit 4, `BLOCKED ON HUMAN LABELING … required=200`. Nothing was written.
- **`entityResolution/test`:** 587 passed.
- **Agent-reported risks:**
  - Only 209 evaluable test items, against the 200 required.
  - Sparse work cells.
  - Cohort bias.
  - ORCID URLs in the queue, while ER.md §15.4 says ORCID-derived data is "never committed".
  - `sealed/` sits beside `labeler/`, so only `labeler/` should be handed out.
  - The `hp5-run-a` directory has mode 700.
  - ER.md §15 and §16 still say that no real queue exists.

## Orchestrator verification

- **Path check:** exactly the 6 reported files are newer than the work order: 5 queue files and ER.md. No `labels` directory exists anywhere in the module.
- **Hash check:** the sealed `queue-manifest.json` sha256, recomputed independently, is `b12d7ac5…e091`, which matches.
- **Full input hashes (R-ER-F2 F-3).** These are the sha256 values the agent computed for HP5 run A, with run B identical. They agree with the abbreviated values in the HP5 report.
  - `match-candidates/part-r-00000.jsonl.gz`: `2ba52a592b7c6cae1635c81452e6488631a0db10c22ec7945acd4f80cf64c0bf`
  - `match-candidates/part-r-00001.jsonl.gz`: `f781b67a62ef8a1b90f6a5cf5e333a979dd1e5a9dd74b00efd9762113d57593e`
- **Full check (§8.2):** `caffeinate -i sbt -batch check`, exit 0, 603 s. core 384, tests 34, hadoop 257, ER 587. Marker `b421e7aae9a674b35eab9c25bcc115149433ec1694f9f71264be733256eb840c` over 394 files.
- **Review R-ER-F2:** REQUEST-CHANGES. The artifacts are correct. Documentation changes wait on the human's F-1 privacy and commit decision (`review-R-ER-F2.md`).
