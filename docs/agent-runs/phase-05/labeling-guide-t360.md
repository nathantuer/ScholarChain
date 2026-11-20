# Labeling guide for queue t360 (H24, rules A1–A11 final)

Prepared by the orchestrator. It holds no labels and no personal data. Paths outside the repository use `<private queue root>` (the location is in the progress ledger) and `<scratchpad>` (the session scratchpad).

## 0. Before you start (5 minutes)

1. **Record the hand-out hash (A8)** in your gate record:
   `sha256(sealed/queue-manifest.json) = 751429bb960100116dbf62319cdc9daac5b483d0720382a5e309dc90a39187b9`.
   You may check it yourself with `shasum -a 256` on that file. That is the only time `sealed/` is touched; do not open the file.
2. **Make your working copy (A9).** Copy only `<private queue root>/hp5-run-a-t360/labeler/` to a working folder outside the repository, for example `~/labeling-t360/`. Work only there.
3. **Copy the helper.** Copy `<scratchpad>/label-helper.html` into the same folder. The scratchpad can be cleared by a reboot, so copy it now. The helper contains no data and sends nothing over the network. It reads `queue.jsonl` in your browser and exports the `labels-template.csv` format. You click every label yourself.

## 1. Labeling (about 20 hours: 223 researcher items at 3–5 minutes, 137 work items at 1–3 minutes)

1. Open `label-helper.html` in Chrome or Safari. Load `queue.jsonl` and enter your initials. The date defaults to today.
2. For each item, compare Left and Right. Values that appear on both sides are highlighted. Open the linked public pages as needed (A6: DBLP, DOI, OpenAlex, ORCID and arXiv pages, plus pages one hop from them).
3. Press **1** MATCH, **2** NON_MATCH or **3** UNSURE (A1). An UNSURE needs a short note saying what is missing (A2).
4. Use **n** for the next unlabeled item, and **←/→** to move. Doing all the work items first is faster: use the "work only" filter.
5. **Save often.** Click Export CSV at the end of every session. That gives `labels-t360-progress-<n>.csv` in Downloads. The browser also keeps your progress, but the CSV is your backup. To resume on another browser, load `queue.jsonl` and then your last progress CSV.
6. When every item is labeled and every UNSURE has a note, the export is named `labels-t360.csv`.

**Spreadsheet alternative.** Open `queue.csv` and `labels-template.csv` side by side and fill in `label`, `labelerInitials`, `labelDate` (`YYYY-MM-DD`) and `note`. Save as CSV with the same header. Rows 146 and 321 of `queue.csv` contain line breaks inside cells.

## 2. The rules (final, H24)

- **MATCH, researcher:** the same natural person as author. A name variant, a transliteration or a changed affiliation alone does not block a MATCH.
- **MATCH, work:** the same work: the same content, author team and contribution.
- **NON_MATCH:** the evidence shows two different people, or two different works. Similar titles do not make the same work.
- **UNSURE:** you cannot decide with confidence. Do not guess, and write a note.
- **Different ORCID iDs (A3):** strong evidence, but not conclusive. If you suspect a duplicate ORCID record, label UNSURE with the note `orcid-duplicate?`.
- **DBLP homonym suffixes (A4)** such as `Wei Wang 0001`: never decisive on their own. Decide from the works, coauthors, affiliations and identifiers.
- **Preprint versus published (A5):**
  - MATCH when the authors and the contribution are the same, even if the title, DOI, year or venue differ.
  - NON_MATCH for an extended journal version, or for a merged or split work.
  - UNSURE when you cannot tell. No special note is needed.
- **Not allowed (A6):** `sealed/`, any pipeline output or score, someone else's labels, and recomputing IDs or splits.

## 3. When you finish

1. Tell the orchestrator before you copy anything into the repository. Under §8.3, the labels must not land while an editing agent is running.
2. Create `modules/entity-resolution/src/test/resources/gold-set/labels/`, and copy `labels-t360.csv` into it. Only you write there.
3. Write `labels-manifest.json` in the same directory (A7). From that directory, in your own terminal, run:
   `python3 -c 'import hashlib,json;print(json.dumps({"files":{"labels-t360.csv":hashlib.sha256(open("labels-t360.csv","rb").read()).hexdigest()}}))' > labels-manifest.json`
4. Record the label file's sha256 in your gate record.
5. The orchestrator then runs the full check and EvaluateRun FULL, and reports the results with the threats to validity (A10) and the work-cell limitations (A11).
