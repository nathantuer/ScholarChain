---
description: Route a controlled, human-approved experiment or evaluation run to experiment-engineer.
argument-hint: "<experiment manifest path> <hypothesis> <environment> <cost cap> <approval reference>"
---

# /experiment

Responsible agent: **experiment-engineer** (L2).

One-run details (only from the arguments):

$ARGUMENTS

## Gates

1. The human has approved the experiment manifest and cost cap. Without an approval reference, stop and ask the human.
2. Scale changes (EMR, ECS, autoscaling) happen only through approved scripts within the approved manifest (P8).
3. Production algorithms and configuration are not changed to improve results. Weak results are reported as measured.
4. Raw results are immutable once written under `experiments/**` or `load-tests/**`.

## Work order for experiment-engineer

Use the experiment-engineer agent to execute the approved experiment, collect raw results immutably, compute summaries from the raw files, and return the full report contract with run IDs and observed cost.

## After the run

documentation-engineer writes up results only after raw outputs are frozen. code-reviewer or test-engineer review when the phase requires it.
