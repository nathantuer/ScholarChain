# Agent-run evidence index (README "Agent-generated deliverable evidence", :2786-2815)

The orchestrator assembled this index on 2026-11-29 under H14-27, from file listings and `git log`.
Nothing was renamed or rewritten. The README's required file names are mapped to the files that
exist. Gaps are named, not filled.

Required per phase: `prompt.md`, `agent-report.md`, `review-report.md` (when applicable),
`test-report.md` (when applicable), `human-gate.md`, `repair-01.md` (when applicable), `commit.txt`.

| Phase | Accepted commit(s) (`git log`) | Prompt | Agent reports | Reviews | Tests | Human gate | Repair records | commit.txt |
|---|---|---|---|---|---|---|---|---|
| 00 | `56a8fb9`; evidence `abdd256` | prompt.md | agent-report.md | yes | n/a | human-gate.md | n/a | yes |
| 01 | `31c4961`, `9b6cd5f`, `158b4a6` | prompt.md | agent-report.md + others | yes | probes | human-gate.md | repair records present | **missing** (hashes in git log) |
| 02 | `d1a7b54`; evidence `7207c1e` | prompt.md | agent-report.md | yes | in reports | human-gate.md | yes | yes |
| 03 | `bc936e0`; evidence `0e74d76` | prompt.md | `*-report*` files | yes | in reports | human-gate.md | yes | **missing** |
| 04 | `4d0db05` (checkpoint), `31be258`; `5cb5c5e` | prompt.md | `*-report-and-verification.md` | `review-R*.md` | TE1, TE2 | `phase-04-acceptance-evidence.md` (**no human-gate.md**) | none named | **missing** |
| 05 | `1d1db94`, `ec0466d` | prompt.md | `ER-*-report-and-verification.md` | `review-R-*.md` | in reports | `phase-05-gate-record-DRAFT.md`, `phase-05-completion-checklist.md`, `phase-05-live-verification-record.md` (**no final human-gate.md**) | none named | **missing** |
| 06 | `5354372`; gate `f4123d5` | **missing** (work orders, e.g. `work-order-S0-spark-engineer.md`) | reports, `emr-run-report-e301.md` | `review-R-*.md` | in reports | human-gate.md, `phase-6-acceptance.md` | none named | **missing** |
| 07 | `ae046ce` | prompt.md | agent-report.md | yes | yes | human-gate.md | yes | yes |
| 08 | `7371bf2` | prompt.md | agent-report.md | yes | test-report.md | human-gate.md | yes | yes |
| 09 | `052f0e5` | **missing** (work-orders/) | agent-reports/ | reviews/ | yes | `acceptance-gate.md` (**no human-gate.md**) | none named | **missing** |
| 10 | `5b31962`; evidence `1b7fd3a` | **missing** (work-orders/) | agent-reports/ | reviews/ | yes | human-gate.md, acceptance-gate.md | none named | yes |
| 11 | `4afde7e`; evidence `ec051a6` | **missing** (work-orders/) | agent-reports/ | reviews/ | yes | human-gate.md, acceptance-gate.md | repair-record.md | yes |
| 12 | `4826cd2`; evidence `0ce68df` | **missing** (work-orders/, `phase-13-preparation.md`) | agent-reports/ | reviews/ | yes | human-gate.md | none named | yes |
| 13 | `ace0710`; evidence `985e03c` | **missing** (work-orders/) | agent-reports/ | reviews/ | yes | human-gate.md | none named | yes |
| 14 | pending (commit A; commit B if deployment proceeds) | prompt.md | agent-reports/ | reviews/ | verification/ | human-gate.md (pre-H14-22; to be updated) | IN14-2, IN14-3, T14-2 | pending |

Phases 01, 02 and 03 have a count of "repair" files that includes names such as `repair` inside
other words. Treat them as present but unchecked.

## Gaps to resolve or disclose before submission

1. `prompt.md` is missing for phases 06 and 09-13.
   - The human's phase prompts may be recoverable from the session transcripts, as was done for
     Phase 14.
   - Otherwise the work orders and preparation files serve as prompts, and that substitution must be
     disclosed.
2. `commit.txt` is missing for phases 01, 03, 04, 05, 06 and 09. The hashes above come from
   `git log`. The orchestrator can write the missing commit.txt files from read-only `git show`
   output, if the human approves.
3. A final `human-gate.md` is missing for phases 04, 05 and 09. Acceptance records exist instead,
   and phase 05's gate record is marked DRAFT. Only the human can confirm their status.
4. Phase 14's human-gate.md, closure.md and handback.md describe the H14-21 state and must be
   updated after the live attempt.
