# Work order ER-K1: entity-resolution-engineer, stale LLM threat text (offline only)

**Authority:** H31 (decision-register.md, 2026-11-20).

**No AWS, credentials, network or live calls.** Owner: entity-resolution-engineer, the only editing agent running. Keep every change limited to the items below.

## Items

1. **The threat text.** In `src/main/scala/scholarchain/er/eval/Analyses.scala`, `Threats`, the `llmPathNotExercised` string (about :313-315) still says the bounded live run "is pending a separate human authorization (H27 Option B)". It is now authorized and run (H30, H31). Replace only the string with:

   > the LLM adjudication path ran live once, bounded and targeted (H30, H31): only the 17-item LLM band of the t360 base run, one model and prompt version (er-adjudication-prompt-v1, er-eval-compat-v3); its per-path rows rest on very few labeled test items, so they are indicative only and not evidence of its quality in general

   - Keep the key `llmPathNotExercised` unchanged (the JSON schema and the compatibility of earlier reports); do not rename it.
   - The text must stay true whether the run left some items unadjudicated or not, so it states no counts beyond the 17-item band.
2. **The test.** In `src/test/scala/scholarchain/er/eval/synthetic/AnalysesSuite.scala` (about :387-391), update the assertions: keep `er-eval-compat-v3` and `!contains("DP-3")`; replace "built and tested offline" and "H27 Option B" with assertions for "ran live once", "H31" and "indicative only", and assert it no longer contains "pending".
3. **ER.md.** Update threat item 7 (about :2864-2866) to the same meaning in one or two lines, keeping the key name.

## Rules

- **No labels.** Never open, read, print or write anything under `gold-set/labels/`, the private queue root, or any real cache, provenance or journal directory. Never read environment secrets or credential files.
- **Writes:** only the three files above, with the Edit tool.
- **Change nothing else:** no other threat, no thresholds, policy, prompts, cache, live-call code, stable IDs or report structure.
- **Budget: 15 minutes of editing, hard.**
- **Validation:** run `sbt -batch "entityResolution/scalafmt; entityResolution/Test/scalafmt"` once at the end. Then run `sbt -batch "entityResolution/testOnly scholarchain.er.eval.synthetic.AnalysesSuite" > <scratchpad>/er-k1-test.log 2>&1; echo "sbt exit=$?"`, at most twice. Before each sbt run, check with `ps` that no other sbt JVM is running; if one is, wait. No full check; the orchestrator runs it.
- **Off limits:** core; build files; staging or committing; `pkill`; `timeout`.
- **Guard blocks:** report them verbatim and never retry.
- **Report:** the report contract in docs/agents.md §7, with the exact diff of the three files.
