# Review R-DCB (code-reviewer, 2026-11-21): APPROVE for D1, C1C2R5 and B1 (1 MINOR, 4 NIT, 3 observations)

Summary by the orchestrator.

**Verified:**
- **D1:** only the version literals changed. They are consistent with the build.sbt Provided scopes, no other Spark or Hadoop pin exists, and the Terraform release label matches.
- **C1C2R5:** all 5 NITs resolved.
- **B1:** the comments are accurate.

## Findings

1. **MINOR (human decision; build-engineer):** the Spark tests ran on scala-library 2.13.18, but EMR ships 2.13.17, so a 2.13.18-only API would first fail on the paid EMR run. Optional mitigation: a one-off test run with scala-library forced to 2.13.17 on the Spark test classpath. That needs a build-engineer work order. The vendor `-amzn` builds are a related, unverified risk.
2. **NIT (domain-engineer):** the non-whole-size test (2.5, 3, 0.25) does not exercise the `isWhole` guard. Use 1.5, 3.
3. **NIT (domain-engineer):** a section comment claims literal assertions, but three cases still match by containment.
4. **NIT (build-engineer):** the `.gitignore` line lacks the leading `/` used by the file's own convention. It works either way.
5. **NIT:** stale "4.2.1" comments in `SparkSmokeSuite.scala` (sent to S6). `HADOOP.md:686-692` has a counter-limit claim that was checked on Hadoop 3.5.0, not 3.4.2 (a risk note for hadoop-engineer).

**Observations:**
- The `close` quirk with infinite values is harmless.
- The review ran while S6 was editing; it read no Spark files.
- The placement of the C2-12 note.

## Orchestrator ruling O24

- Finding 5's Spark part is added to S6.
- Findings 2 to 4 go to a final small cleanup pass after S6 (domain-engineer, then build-engineer).
- Finding 5's Hadoop part is recorded as a risk: no Phase 6 Hadoop rerun is planned, and it is verified at the EMR run.
- Finding 1 goes to the human in the readiness report as an optional pre-EMR step.
