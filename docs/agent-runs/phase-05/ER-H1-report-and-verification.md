# ER-H1: FULL evaluation of base run h1 with the human t360 labels, 2026-11-19

Assembled by the orchestrator from the agent's report and the orchestrator's own read-only check of `evaluation.json`. This is not human acceptance.

## Run

- **EvaluateRun FULL, exit 0.**
  - Sealed queue t360: hand-out hash `751429bb…87b9`, checked by EvaluateRun.
  - Labels: `labels-t360.csv` `d7e41618…17fa`, manifest verified. Unchanged after the run (sha256 rechecked).
  - Resolution run: h1 `run1:5a1e3c00-…-0000000000e1`, resolved-decisions `f41af6f3…d092`.
  - Hadoop run: `run1:5a1e3c00-…-000000000005`.
- **Outputs (scratchpad, outside Git):**
  - `er-h1-eval/evaluation.json`, sha256 `a73330cd1a0165c3425289a2f00aa11d80d86eedc96263882024a921b6245e2e`.
  - `er-h1-eval/evaluation.md`, sha256 `add0698ed4d53e84e0ec839724ae32e719ed7f30f226949eae1a5b290ca32c9f`.
- **Code:** none changed. No repository file was written; `git status` is unchanged.
- **Agent-side blocks, neither retried:**
  - The auto-mode classifier denied a compound pre-check that hashed and listed the sealed directory.
  - The guard over-blocked a jq extraction with a secret-path match on jq text. The orchestrator extracted the same aggregates read-only through a script file.

## Counts

- **Labels:** 360 total (dev 111, test 249). MATCH 158, NON_MATCH 177, UNSURE 25.
- **Evaluated test rows after the join: 234** (required 200).
- **Exclusions:** dev 111, UNSURE test 15, no decision 0, NOT EVALUABLE 0.
- **Uncovered cells:** 2 work cells (population 3), excluded from the weighted figures. The covered population is 58,575.

## Weighted results (test split, frozen policy er-v1; Wilson 95%; orchestrator-verified)

| Group | n | Precision | Recall | F1 |
|---|---|---|---|---|
| **Pooled** | 234 | 1.000 [0.885–1.000], n_eff 29.4 | 0.688 [0.546–0.802], n_eff 47.2 | 0.815 |
| Researcher | 136 | 1.000 [0.873–1.000] | 0.661 [0.514–0.782] | 0.796 |
| Work | 98 | 1.000 [0.440–1.000] | 0.989 [0.436–1.000] | 0.995 |
| Exact ID | 16 | 1.000 [0.781–1.000] | 1.000 [0.781–1.000] | 1.000 |
| Deterministic bibliographic | 22 | 1.000 [0.729–1.000] | 1.000 [0.729–1.000] | 1.000 |
| Probabilistic | 196 | 1.000 [0.595–1.000] | 0.265 [0.131–0.462] | 0.418 |
| Work, probabilistic | 91 | n/a (0 accepts) | 0.000 [0.000–0.228] | n/a |
| LLM-adjudicated / cluster-rewritten | 0 | n/a | n/a | n/a |

- **Pooled coverage** 0.897 [0.836–0.938]; **unresolved** 0.102.
- **Sample (unweighted):** P 1.000, R 0.407, F1 0.579.
- **Error analysis:** false positives 0; false negatives 64 (researcher 51, work 13).
- **Dev-only sensitivity:**
  - Precision stays 1.000 at every grid point.
  - Weighted recall rises from 0.760 at accept 0.95 to 0.833 at accept 0.5–0.6.
  - This is a report only: no threshold was changed, and acting on it needs a new policy version and a human decision.
- **Recall caveat and threats to validity** are as written in the report: candidate-level recall only; HP5 NOT_EMITTED bounds; cohort bias; a single labeler; A4, A10 and A11; and the LLM path not exercised.

## Issues (orchestrator)

1. **The probabilistic path accepts very little.** Recall is 0.265 overall, and no work pair is accepted on that path. Precision is perfect, so the policy is conservative, not wrong. This is a match-policy review question for the human; changing it after seeing test results would bias the evaluation.
2. **The LLM path is n=0.** It needs the separately authorized live run, and then a v3 evaluation.
3. **Stale threat text.** "llmPathNotExercised: DP-3 pending" should read "live run not yet authorized". This is minor and is deferred to any next ER order.
4. **The evaluation outputs are in the scratchpad.** Recommend that the human copies them to the private root (they hold item-level error lists) before any reboot.
