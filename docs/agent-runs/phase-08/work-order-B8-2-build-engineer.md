# Work order B8-2: build-engineer, opt-in run path for RequiresAws suites (human decision H8-6)

Budget: 40 minutes. Write `build.sbt` and `project/*` only. No AWS call; **never run a
`RequiresAws` test**; no Git writes. Report with the §7 contract.

## Requirement (H8-6, verbatim)

"Implement the explicit, opt-in execution path for RequiresAws integration tests for Phases 7 and
8. Preserve all existing safety controls. Default local builds and sbt check must remain
AWS-isolated. Do not execute any live AWS tests."

## Design constraints

- `sbt check`, `sbt test`, `<project>/test` and every default task keep excluding the tag and keep
  `awsIsolationEnv` exactly as today. Nothing changes unless the human opts in explicitly.
- The opt-in is a **dedicated command or task** (for example an alias such as `awsIt` / an input
  task `awsIntegrationTest`) that:
  - runs **only** suites tagged `RequiresAws` (`--include-tags=RequiresAws`), in the projects that
    have them (storage: `S3ObjectStoreIT`, `DynamoDbTableIT`, `NeptuneIT`, `S3VectorsIT`; rag:
    `TitanLiveIT`, `VoyageLiveIT`, `RetrievalLiveIT`), optionally one project or suite at a time;
  - refuses to start unless an explicit opt-in environment variable or system property is set (for
    example `SCHOLARCHAIN_AWS_IT=1`) **and** a named AWS profile is given (for example
    `SCHOLARCHAIN_AWS_IT_PROFILE`); it never reads credentials itself and passes only the profile
    name and Region to the forked JVM; the suites' own variables (bucket, table, index names) pass
    through by name;
  - leaves the rest of the isolation in place where possible (for example instance-metadata access
    stays disabled) and does not write `.claude/.last-test-run` (`markTestRun` stays tied to
    `check`);
  - prints which suites it would run and a one-line warning that it makes billable AWS calls.
- `verifyBuildPolicy` keeps passing; extend it, if practical, to assert that `check`'s test options
  still exclude the tag and that isolation is unchanged for the default `Test` configuration.
- Update the comment at build.sbt:86 ("There is no run path …") to describe the new opt-in path and
  that it needs a recorded human approval for each live run.

## Validation (offline only)

- `sbt -batch verifyBuildPolicy` exit 0.
- Show that the default path is unchanged: `show storage/Test/testOptions`, `show rag/Test/envVars`
  (still excluding the tag; isolation present).
- Show the opt-in refusal without the opt-in variable (run the new command **without** the
  variable and confirm it refuses before running any test). Do **not** run it with the variable set.
- If the new command has a dry-listing mode (prints the suites it would run without running them),
  run that only if it cannot reach AWS.
- No full `sbt check` (the orchestrator runs one at the end).
