# Work order DP3-B2: build-engineer, test isolation for Anthropic credentials (R-DP3B MINOR-1, MINOR-2)

**Authority:** H23 (prepare DP-3 offline) and `review-R-DP3B.md`. This is a precondition of ER-G1. Owner: build-engineer, the only editing agent running.

## Items

1. **MINOR-1.** Extend `awsIsolationEnv` (`build.sbt:89-118`) so that forked tests also blank every credential and endpoint environment variable the Anthropic Java SDK 2.75.0 reads.
   - At least `ANTHROPIC_API_KEY`, `ANTHROPIC_AUTH_TOKEN` and `ANTHROPIC_BASE_URL`.
   - Also any profile, federation or identity-token variables the SDK reads. Determine these from the resolved 2.75.0 jars with `jar tf`, `javap`, or `strings` on the constant pool. Do not guess. List what you found and where.
   - If blanking a value differs from unsetting it for the SDK, say so. `checkTestIsolation` must enforce the new entries, and a test (or verifyBuildPolicy) must fail if one is removed.
2. **MINOR-2.** Correct the comment at `build.sbt:93-94`. The AWS SDK core and the Anthropic SDK are now on the entityResolution classpath. If feasible from the jars, state whether an empty value counts as unset; otherwise keep it marked unverified.
3. **Validation.** Run `sbt -batch verifyBuildPolicy "entityResolution/test" > <scratchpad>/dp3b2-test.log 2>&1; echo "sbt exit=$?"` once. Do NOT run the full check.

## Rules

- **No network, AWS or credentials.** Never print environment values.
- **Writes:** `build.sbt` and `project/*` only, with the Edit tool.
- **Budget: 20 minutes, hard.** Run `date` at the start and the end.
- **Guard blocks:** report them verbatim and never retry. No staging or committing.
- **Scratchpad:** `<scratchpad>`.

## Report

The §7 contract, plus:
- the variables found, with evidence;
- the lines changed;
- the test result line.
