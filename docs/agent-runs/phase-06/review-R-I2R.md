# Review R-I2R (code-reviewer, 2026-11-21): REQUEST-CHANGES (1 MAJOR, 3 MINOR, 2 NIT)

Summary by the orchestrator.

**R-I2 findings F1-F8 and F10-F12: all RESOLVED in the code.** The reviewer could not observe infra-engineer's 33 script tests: the harness overwrites its output file.

## New findings

1. **N1 (MAJOR, unverified, reviewer's knowledge).** The instance role grants `s3:GetObject` only on `spark-events/*`. Spark's event-log folder check first sends a HEAD to the bare key `spark-events`, which then gets 403, not 404. S3A and EMRFS treat 403 as an error, so the run could fail at start-up. The same may apply to `output` and `work`.
   - **Fix:** allow GetObject (HEAD) on the exact keys `spark-events`, `output` and `work`, or state why it is not needed.
   - This is an IAM change, so the human's security review covers it at plan review.
2. **N2 (MINOR).** The lifecycle filter `object_size_greater_than = 0` is unverified at the API level, though it fails closed. Add a README review step: the plan must show it, and a read-only `get-bucket-lifecycle-configuration` after apply must confirm it.
3. **N3 (MINOR).** The claim that `/dev/tty` cannot be confirmed non-interactively is overstated: a pseudo-terminal wrapper can feed it. Reword the header and the README.
4. **N4 (MINOR, documentation).** Destroying `emr-run` reads the marker. Document that `emr-run` must be destroyed before the bucket is emptied, and give the `-refresh=false` fallback.

**NITs:** `./` segments in prefixes; the stdout of `s3 cp` is not redacted.

**Verified:**
- no precondition or validation can be bypassed short of editing the code;
- the order of the first `emr-run` plan is fine;
- the redaction regex is correct.

## Orchestrator ruling O22

Everything goes to **I2R2** (infra-engineer), with the NITs included. A code-reviewer re-review follows.
