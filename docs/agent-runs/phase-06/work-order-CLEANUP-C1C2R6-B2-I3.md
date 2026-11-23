# Cleanup work orders C1C2R6, B2 and I3 (run in parallel; only C1C2R6 edits relevant files)

Budget: 30 minutes each, hard. No AWS, no commits.

## C1C2R6: domain-engineer (`modules/core/**`); see `review-R-DCB.md`

1. **NIT 2:** in the non-whole-size test in `Phase6ContractSuite`, use fromValue 1.5, toValue 3 and overlap 0.25. The lower bound becomes 1/3.5 ≈ 0.286, so the test fails without the `isWhole` guard. Keep the expected error vector literal.
2. **NIT 3:** make the three remaining contains-match cases (schemaVersion, policyVersion, provenance.sourceType, at about :752-758) literal with the complete error vector, or narrow the section comment at :491. Prefer the literal form.

Run `sbt -batch "core/test"` (check `ps` first).

## B2: build-engineer (`.gitignore`); see `review-R-DCB.md`

- **NIT 4:** change line 79 to `/infra/terraform/**/run.auto.tfvars`, the file's anchoring style.
- Confirm with `git check-ignore -v infra/terraform/emr-run/run.auto.tfvars`.
- Do not run sbt.

## I3: infra-engineer (`infra/terraform/**`, `scripts/**`); see `review-R-I2R2` in `progress-ledger.md` (O23) and `modules/spark/SPARK.md` §1.0

1. In `emr-preflight.sh`, print an INFO line when `--bucket` is given together with `--skip-aws`, saying the lifecycle check was skipped.
2. Add `[--bucket <bucket_name>]` to the README §3.1 preflight call, or add a second call after the base apply.
3. Fix the line width of the `emr-upload-inputs.sh` header.
4. **`graphrun_master`:** read SPARK.md §1.0 (cluster usage, from S6). If it says GraphRun takes its master from spark-submit when `--master` is omitted, keep the variable empty by default. Update the README and the variable description to say "leave empty; spark-submit `--master yarn` supplies it (SPARK.md §1.0)".
   - Check that the step arguments match every argument SPARK.md §1.0 lists as required for the cluster.
   - If SPARK.md requires anything the step lacks, add it and report it.
5. Run fmt, validate in both roots, `bash -n` and the harness. Do not run sbt.
