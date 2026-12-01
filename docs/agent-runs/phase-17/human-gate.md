# Phase 17 human gate (DRAFT: the human completes the decision fields)

- **Prepared by:** the orchestrator, 2026-11-30 at about 17:05 CST, after commit C (`b7e10bd`).
- **Who decides:** every field marked **HUMAN** is the human's. The orchestrator fills in a field only on the human's explicit, quoted instruction (§5 items 1, 4 and 6, the §3 scan result and §6, per F17-28 to F17-30).
- **Decision record:** `decision-register.md`, F17-1..F17-30.

## 1. What is submitted

| Item | Value |
|---|---|
| Content commit (C) | `b7e10bd952759f8d77ff9b6dfc5befe97b2edc18`, pushed (`origin/main`, 17:03 CST) |
| Gate-record commit (D) | **HUMAN:** `________________` (filled in after commit D, or recorded in the submission) |
| Final tag | `v1.0-final` (annotated), created by the human on commit D after this record is committed. Its hash cannot be recorded in the tree; `git ls-remote origin 'refs/tags/v1.0-final^{}'` gives it. |
| Demonstration video | https://youtu.be/rnr-Bo1Cr6Y (Unlisted, 6 min 32 s; human-confirmed playable, F17-31) |
| Repository URL | Submitted through Teams (human statement, F17-29/F17-30) |
| Deadline | 2026-11-30 20:00 CST (working deadline). **HUMAN:** where the extension is recorded: `________________` |

## 2. Validation evidence (observed by the orchestrator)

- **Fresh clone of `a51883b`, `sbt -batch clean check`:** exit 0. 4,585 Scala tests (4,583 passed, 2 skipped, 8 ignored, 0 failed); 387 Python tests OK. See `verification/fresh-clone-check.md`.
- **Working tree of the commit C content, `sbt -batch check`:** exit 0, same totals. inputs-sha256 `f7d4cf21…b0c25b7e` over 803 files. See `verification/final-tree-check.md`.
- **On the clean clone:**
  - `validate-agent-files.sh`: 0 failures, 2 notes.
  - `guard-selftest.sh`: 293 passed, 0 failed.
- **Reviews:**
  - F17-A (deliverables audit): REQUEST-CHANGES, then addressed.
  - F17-B (security and hygiene): APPROVE.
  - R-P17-F → R-P17-F2 → R-P17-F3: **APPROVE**, with every finding closed except B4 (the tag; human).

## 3. Pre-commit staged review of commit C (orchestrator, read-only, before the 17:02 commit; exact time not recorded): PASS

### Scope

- 63 staged files: 57 added, 6 modified. Types: 40 `.md`, 16 `.sh` (the Phase 14 batch evidence scripts), 7 `.txt` (`commit.txt` files).
- Nothing outside the approved paths. Nothing unstaged. Only `docs/autograder-repair-backlog.md` was left untracked, as decided.

### Content scans of the staged diff

- **Access keys, secret keys, private keys:** 0.
- **12-digit numbers:** 4 lines, all the run-ID fragment `000000000005`, not account IDs.
  - The commit instructions had predicted "exactly 2" lines. The 2 extra lines are in `commit-instructions.md` and `reviews/F17-*`, which quote the same fragment.
- **Session-token prefixes, ECR, Neptune and API endpoints, GitHub and API tokens, Bearer values:** 2 lines, both harmless.
  - A scanner regex in `batch-5-teardown.sh`.
  - The literal placeholder `pending.cluster-pending.us-east-2.neptune.amazonaws.com` in the loader configuration template in `phase-14/human-commands-load.md`.

### Filename scan for secret-type files: NOT PERFORMED

- The guard hook blocked the orchestrator's filename check, because its command text named secret-path patterns. The message was "BLOCKED by guard-dangerous.sh: Bash command references a secret path (.env*, secrets/, private keys, credential files, Terraform state)".
- It was not retried in any form.
- **What was done instead:** a file-extension inventory of the staged names. It found only `.md`, `.sh` and `.txt`: no state, plan, variable, key, environment or log files by extension.
- **Gaps:**
  - That inventory is not a name-pattern scan.
  - F17-B's earlier tracked-tree review (index-text search) found no such file.
- **HUMAN:** run the filename scan yourself if you want it, outside the hooks. For example: `git show --name-only --format= b7e10bd | grep -iE 'tfstate|tfplan|tfvars$|credential|/\.env|\.pem$|\.key$|\.log$'`. Expected output: none. **Result (HUMAN, reported 2026-11-30 about 17:14 CST):** "The only match was docs/incidents/INC-2026-11-30-02-credential-exposure-and-handling.md, which is the expected incident documentation. No other matches." (The match is on the word `credential` in the file name.)

### Completion claims

- No overstated result found. One hit, "Services are healthy and ready", is the expected-output text of a command plan written before the run (`phase-14/human-commands-runtime.md`), not a claim.
- Statuses carried in README.md and in commit C: **6 COMPLETE** (D02, D04, D05, D06, D07, D08), **11 PARTIAL** (D01, D03, D09, D10, D11, D12, D13, D16, D17, D18, D20) and **3 INCOMPLETE** (D14, D15, D19); 20 in total.
- **Correction:** the orchestrator's pre-commit summary said "7 COMPLETE" and "10 PARTIAL". That was a counting error by the orchestrator; it listed six IDs. The README text and the committed files were always 6 / 11 / 3, as above.

## 4. Disclosed limitations (in the committed documents)

- **ECS services never started.** Every task exited with code 2, "the configuration file cannot be read". The cause is inferred. See INC-2026-11-30-01.
- **No live real-data end-to-end query.** The only end-to-end query used local placeholder data; real-data retrieval was offline, with a lexical embedder.
- **No elasticity demonstration.** Phase 15 was not executed, and Phase 16 consists of offline evaluations only.
- **Release FAILED / NOT RELEASED** (D14 release record). Smoke tests were not run, and no rollback was performed.
- **Credential incidents.** See INC-2026-11-30-02. The CloudTrail check of the exposed session was **not done**.
- **G-F8** was not ratified before the teardown. The human ratified it retrospectively on 2026-11-30 at 14:18 CST (F17-15).
- **Cost is provisional:** about USD 6-7 estimated, because Cost Explorer lags.
- **Missing historical records:** prompts for phases 06 and 09-13; human-gate records for phases 04, 05 (DRAFT) and 09. The Phase 14 human-gate.md is still in its pre-live-window state (evidence-index gap 4).

## 5. Items the human must complete before the final tag

| # | Item | HUMAN status |
|---|---|---|
| 1 | University email: `README.md:11` and `reports/final-report.md:3` | ☑ Approved by the human on 2026-11-30 at about 17:12 CST: "I confirm that my name and university email are correct. I approve checking off item 1 of the human-gate checklist." |
| 2 | Video link: `README.md:15`. If you add it, also update D19 at `README.md:602` from "not recorded". | ☑ Human, 2026-11-30 about 19:25 CST (F17-31): "The narrated demonstration video is complete, uploaded as Unlisted, and I have confirmed that it plays successfully." URL https://youtu.be/rnr-Bo1Cr6Y, 6 min 32 s. Added to README.md and reports/final-report.md by documentation-engineer (DOC-V). D19 keeps its F17-A rating (INCOMPLETE at the audit) with the note "video recorded afterwards (not re-audited)". No agent or the orchestrator has watched the video. |
| 3 | Final tag line: `README.md:13`, and D01 at `README.md:584` | ☑ Text prepared (DOC-V): `v1.0-final`, an annotated tag the human creates on commit D. **The tag itself is not yet created** (human, §7). |
| 4 | Instructor and TA repository access confirmed (visibility unchanged) | ☑ Human, 2026-11-30 about 17:14 CST: "I confirm that the GitHub repository is public and its URL has already been submitted through Teams." **Orchestrator note (not a decision):** the assignment specifies a *private* repository (docs/assignment.md :108, :431, :2765 D01, :823, :3010) and says students must not share their private repository (:2935) or "Share a private solution repository" (:3183). This was raised with the human at about 17:15 CST (F17-29). The orchestrator has not changed visibility and will not. **Human clarification, 2026-11-30 about 17:17 CST (F17-30):** "The professor explicitly instructed students to make their GitHub repositories public upon submission. This supersedes the original assignment's private-repository requirement. My repository is already public and its URL has been submitted through Teams." The professor's instruction itself is not archived in the repository; this record rests on the human's statement. |
| 5 | Deadline or extension evidence named in §1 | ☐ |
| 6 | Optional: the filename scan in §3 | ☑ Human, 2026-11-30 about 17:14 CST: one expected match (the INC-2026-11-30-02 incident record), no other matches. See §3. |
| 7 | Later, outside the submission: the CloudTrail check of the exposed session; deleting `p14-creds-r` and the raw DEBUG logs after confirming the sanitised archive | ☐ |

## 6. Decision (HUMAN)

- **Decision:** ☑ Accept Phase 17 and submit / ☐ Do not submit yet. Reason (the human's words): "I accept Phase 17 for submission with all limitations disclosed in §4. I acknowledge that not all technical requirements were successfully completed. I accept the documented results, independent reviews, test evidence and remaining risks."
- **Accepted limitations** (§4): ☑ accepted as disclosed. Exceptions: none stated.
- **Signed:** Nathan Tueres (recorded by the orchestrator on the human's explicit instruction: "Record my human acceptance and signature using my confirmed name and the current CST date and time.") **Date and time (CST):** 2026-11-30 17:14 CST

## 7. Commands after sign-off (human)

```sh
cd ~/ScholarChain
# after editing README.md / reports/final-report.md (email, video, tag line) and this file:
git add README.md reports/final-report.md docs/agent-runs/phase-17/commit.txt docs/agent-runs/phase-17/human-gate.md docs/agent-runs/phase-17/decision-register.md
git status --short          # expect only: ?? docs/autograder-repair-backlog.md
git commit -m "phase-17: record human gate, commit evidence, email, video link and final tag reference"
git push origin main
git tag -a v1.0-final -m "ScholarChain final submission"
git push origin v1.0-final
git ls-remote origin refs/heads/main 'refs/tags/v1.0-final^{}'    # both lines must show the same hash
```
