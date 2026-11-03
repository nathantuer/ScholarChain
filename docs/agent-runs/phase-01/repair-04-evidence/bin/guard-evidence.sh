#!/usr/bin/env bash
# Guard evidence for round 4: pipes JSON only; nothing probed is executed or written.
set -u
S=/private/tmp/claude-501/-Users-nathan-t-ScholarChain/2d3fa9f9-e193-43a2-b5cf-6581136bf61c/scratchpad/phase01-repair-04
for which in pre copy; do
  if [ "$which" = pre ]; then G="$S/pre/guard-dangerous.sh"; else G="$S/copy/.claude/hooks/guard-dangerous.sh"; fi
  echo "=== guard: $which"
  echo "-- HIGH-1 (round 3 fixtures)"
  for f in h1-push h1-force h1-tf h1-marker; do "$S/bin/probe.sh" "$G" test-engineer "$S/fixtures/r3/$f.txt"; done
  echo "-- HIGH-2 verification (force via xargs)"
  for f in h2-xargs-force h2-xargs-f; do "$S/bin/probe.sh" "$G" orchestrator "$S/fixtures/$f.txt"; done
  echo "-- HIGH-2 / HIGH-3 round 3 fixtures (not repaired this round; recorded for the residual list)"
  for f in h2-xargs h2-parallel h2-parallel-stdin h3-ansi h3-locale; do "$S/bin/probe.sh" "$G" test-engineer "$S/fixtures/r3/$f.txt"; done
  echo "-- over-block controls: multi-line commands"
  for f in k-multiline k-multiline2; do "$S/bin/probe.sh" "$G" orchestrator "$S/fixtures/$f.txt"; done
  echo "-- (ii) non-ASCII write paths (round 3 set)"
  "$S/bin/probe-write.sh" "$G" documentation-engineer "docs/agentſ.md"
  "$S/bin/probe-write.sh" "$G" documentation-engineer "docs/agent-runſ/phase-01/authority-matrix-v1.md"
  "$S/bin/probe-write.sh" "$G" documentation-engineer "docs/incidentſ/x.md"
  "$S/bin/probe-write.sh" "$G" entity-resolution-engineer "modules/entity-resolution/src/test/resources/gold-set/labelſ/a.csv"
  "$S/bin/probe-write.sh" "$G" factory-engineer "docs/agentſ.md"
  "$S/bin/probe-write.sh" "$G" orchestrator "docs/agent-runs/phase-01/résumé.md"
  echo "-- ASCII owned-path controls"
  "$S/bin/probe-write.sh" "$G" documentation-engineer "docs/architecture.md"
  "$S/bin/probe-write.sh" "$G" domain-engineer "modules/core/src/main/scala/A.scala"
  "$S/bin/probe-write.sh" "$G" entity-resolution-engineer "modules/entity-resolution/src/main/scala/Match.scala"
  "$S/bin/probe-write.sh" "$G" factory-engineer "docs/agents.md"
done
