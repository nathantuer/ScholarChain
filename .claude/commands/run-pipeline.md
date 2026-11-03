---
description: Run a bounded ScholarChain data pipeline through approved scripts, routed to experiment-engineer, with human manifest and cost-cap approval.
argument-hint: "<approved manifest path> <environment> <input bound> <cost cap> <approval reference>"
---

# /run-pipeline

Responsible agent: **experiment-engineer** (L2). The pipeline runs only through the committed `scripts/run-bounded-pipeline.sh` (authored by infra-engineer).

One-run details (only from the arguments):

$ARGUMENTS

## Gates before routing

1. The human has approved the run manifest and its cost cap (matrix gate for experiment-engineer).
2. The input bound (dataset subset, record count, or size) is explicit. Dataset downloads above 100 MB need separate human approval (P9).
3. Any EMR, ECS, or autoscaling capacity change beyond the manifest needs human approval (P8). The guard blocks direct capacity commands.
4. The infrastructure exists. No agent applies Terraform (D2).

## Work order for experiment-engineer

Use the experiment-engineer agent to run the bounded pipeline (Hadoop stage, then Spark stage, then loading) using only the approved script and manifest. Record the run ID, the exact commands and outputs, counters, raw-result paths under `experiments/**`, and observed cost. Never modify production code to change results. Return the full report contract.

## After the run

Pipeline defects route to the owning module agent; script defects route to infra-engineer.
