# Work order ER-F3: entity-resolution-engineer, P3 privacy, a queue target of 360, documentation repair

**Authority:**
- **H22** (`decision-register.md`): the P3 privacy choice; the target 300 → about 360, provisionally approved; the documentation corrections.
- **Review:** `review-R-ER-F2.md` (F-1, F-2).

Owner: entity-resolution-engineer, the only editing agent running. **Labeling does not begin. No labels are created.**

## Read first

- `decision-register.md` H8, H20–H22.
- `review-R-ER-F2.md`.
- `ER-F2-report-and-verification.md` (commands, run h1, the queue facts).
- ER.md §15 (including §15.4 and §15.8), §16.2 (lines 2228–2236) and §12.7.
- `gold-set/queue/LABELING.md`.
- `review/ReviewQueue.scala` (`Target` at :87, the fill at :121 and :358), `review/QueueRun.scala`, and `ReviewQueueSuite`.

## Paths

| Name | Path |
|---|---|
| Current queue (in the repository, untracked; personal data) | `<repo>/modules/entity-resolution/src/test/resources/gold-set/queue/hp5-run-a/` |
| Private root (outside Git) | `<private queue root>/` |
| HP5 inputs (read only) | `<scratchpad>/p5-real-run-a`, Hadoop run `run1:5a1e3c00-0000-4000-8000-000000000005` |
| Resolution run (read only) | `<scratchpad>/p5-er-run-h1/derived/entity-resolution/run=run-5a1e3c00-0000-4000-8000-0000000000e1` |

## Items (in order)

### 1. Target 360, with the existing selection preserved (code)

- Change `ReviewQueue.Target` to 360. **Do not change** the quotas, the strata, the split function, the item-ID function, or the hash domain used for sampling.
  - If the sampling hash includes `Version`, keep the version string, so that the current selection survives.
  - Record the target in the sealed manifest if it is not recorded there already.
  - Document in ER.md §15 why the version string is kept or changed. Mark it PROPOSED.
- **Expected property:** quota picks are unchanged. Fill takes the next-lowest leftover hashes, so the 300-item queue is a subset of the 360-item queue, with identical item IDs, split, sampling reason, primary stratum and band.
- **Tests (synthetic):**
  - At Target 360 the selection, item IDs, splits and reasons of the Target 300 selection are a subset. Use the frozen `LegacySelection` at 300, or the generator with the target as a parameter.
  - Update the tests that pin 300, and list them.

### 2. Validation run

`sbt -batch "entityResolution/test" > <scratchpad>/er-f3-test.log 2>&1; echo "sbt exit=$?"`. At most twice in this whole order.

### 3. Move the 300-item queue out of the repository (P3)

- Create `<private queue root>/`.
- **Move** `<repo>/…/gold-set/queue/hp5-run-a` to `<private queue root>/hp5-run-a-t300`. Use one plain `mv` of that one directory. **No `rm`.**
- Afterwards, the repository must hold no queue file containing personal data. `gold-set/queue/` keeps only `LABELING.md`.
- Confirm that the moved files' sha256 values still equal ER.md §15.8.

### 4. Regenerate at 360, outside the repository

- Run QueueRun as in ER-F2, with the same inputs and run h1, and with `--output <private queue root>/hp5-run-a-t360`. Run it after item 2 passes.
- **Verify explicitly**, with a read-only python3 `-I` script that prints to stdout only:
  - every item ID of t300 is in t360, with the same split, sampling reason, primary stratum, band and evidence row;
  - the t360-only items, counted by split, stratum and kind;
  - the new test count. About 251 is expected; report the actual number.
  - Any deviation from the subset property is a finding to report, not something to hide.
- Run EvaluateRun on the t360 queue with an empty temporary labels directory in the scratchpad. Expect exit 4.

### 5. Documentation (P3 and F-2)

- **ER.md §15.4 and LABELING.md:** queue files with personal data live outside Git (a private directory the human chooses). The repository records only their sha256 values and the non-sensitive documentation (H22, H8). LABELING.md tells the labeler where the queue is handed out: only `labeler/`.
- **ER.md §15.8:** replace the entries with the t360 hashes (all five files and the run provenance). Keep the t300 hashes as superseded, for traceability. State that the files are not in Git.
- **Correct every stale statement** listed in R-ER-F2 F-2: ER.md:1237-1238, 1250-1251, 1429-1432, 1443-1445, 1982-1984, 2186, 2233-2234, and LABELING.md:4-6. Report the real-run facts where the text says "measured in ER-F2", citing `ER-F2-report-and-verification.md`.
- **The pair-fallback check** (ER.md:2231-2234). On run h1, count the decisions that cite no `mc1:` ID, and the queue items whose candidate source record IDs are not exactly two. Use read-only python3 `-I` over the gz outputs and t360 `sealed/strata.jsonl`, printing to stdout. Record the counts in ER.md and say whether the risk applies.

## Rules

- **No labels.** Never write, pre-fill or suggest a gold label, or any path under `gold-set/labels/`. The private directory must not contain a `labels` segment.
- **No network, AWS, live model calls or downloads.** The HP5 inputs and run h1 are read only.
- **Writes:**
  - module files, with the Edit or Write tools;
  - the tool outputs (QueueRun);
  - the one `mv` and the one `mkdir -p` above.
  - No other Bash file writes, and no `rm`.
- **Budget: 40 minutes of editing, hard.** Run `date` at the start and after each item.
- **Do NOT run the full check.** Guard blocks are reported verbatim and never retried. Keep globs, `.*` regex words, Markdown and the test-marker path out of Bash text.
- **Off limits:** core; quotas; scoring and policy; staging or committing; `pkill`; `timeout`.
- **Pending human decisions stay open:** the labeling defaults, R-ER-F1 Q1–Q5, DP-3.
- **Scratchpad:** `<scratchpad>`.

## Report

The §7 contract, plus:
- the version and hash-domain decision;
- the tests changed and added;
- the subset verification output;
- the t360 statistics (as in ER-F2 step 4) and the hashes;
- the EvaluateRun output;
- the pair-fallback counts;
- the list of ER.md and LABELING.md lines changed;
- the `entityResolution/test` result line;
- every `date` reading.
