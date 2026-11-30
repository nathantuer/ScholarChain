# Set-1 plans (G-F2): human-run commands. Plans only; each apply is a separate human step

These roots are planned from **commit A (58399dc)**. Their code is not changed by IN14-4, Sv14-1 or
T14-3, so the plans stay bound to commit A and to commit B.
- Order: base → foundation → identity → data (`scripts/plan.sh --list-order`).
- Keep every value that names the account (ARNs) in a **private** var file outside the repository.
  Do not paste it into evidence.

## 0. Prerequisites (from the read-only checks)

- Identity confirmed; headroom ≥ $10; base bucket MATCH; the e301 marker hash verified.
- `aws bedrock list-inference-profiles` gave the Haiku 4.5 inference-profile ID, here `<HAIKU_PROFILE_ID>`.
- Session Manager plugin installed (needed later, at G-F4).

## 1. Private window var file (outside the repository)

Create `~/ScholarChain-private/phase14-window.tfvars` and fill it in by hand:

```hcl
# existing private values (trusted_principal_arns etc.) stay in your course var file
model_invoke_enabled    = true
query_embedding_enabled = true
generation_model_arns = [
  "arn:aws:bedrock:us-east-2:<ACCOUNT>:inference-profile/<HAIKU_PROFILE_ID>",
  "arn:aws:bedrock:us-east-1::foundation-model/<HAIKU_MODEL_ID>",
  "arn:aws:bedrock:us-east-2::foundation-model/<HAIKU_MODEL_ID>",
  "arn:aws:bedrock:us-west-2::foundation-model/<HAIKU_MODEL_ID>",
]
loader_role_enabled      = true
embedding_ingest_enabled = true
```

- `<HAIKU_MODEL_ID>` is the profile ID without its `us.` prefix.
- Confirm the destination Regions with
  `aws bedrock get-inference-profile --inference-profile-identifier <HAIKU_PROFILE_ID> --query 'models[].modelArn' --output text`.
  Use exactly the ARNs that command prints (they contain no account ID).
- Also confirm that `trusted_principal_arns` in your course var file names the role you will use.
  The data loader role trusts only those principals.

## 2. Plans (from `~/ScholarChain`, HEAD 58399dc plus untracked docs and the smoke-test change)

```sh
cd ~/ScholarChain
export AWS_REGION=us-east-2 AWS_PAGER=""
P=~/ScholarChain-private/plans/phase-14; mkdir -p "$P"
C=<your private course var file>
W=~/ScholarChain-private/phase14-window.tfvars

scripts/plan.sh --root base       --plans-dir "$P" --var-file "$C"
scripts/plan.sh --root foundation --plans-dir "$P" --var-file "$C"
scripts/plan.sh --root identity   --plans-dir "$P" --var-file "$C" --var-file "$W"
scripts/plan.sh --root data       --plans-dir "$P" --var-file "$C" --var-file "$W"
```

Terraform warns about undeclared variables when one var file carries variables for another root.
That warning is harmless. If `plan.sh` refuses, report the STEP FAIL line.

## 3. What to paste back for review (redacted)

For each root: the `STEP plan OK` line, the plan summary ("Plan: N to add, M to change, D to
destroy"), the PLAN-SHA256 line, and the resource addresses to be **changed or destroyed**.

Expected:

| Root | Expected plan |
|---|---|
| base | **No changes**. Anything else is stop S7 |
| foundation | outputs only, or a small add |
| identity | about 19 to add, plus the model and query-embedding grants; **0 to destroy** |
| data | about 12 to add, plus loader role (+2) and embedding ingest (+2); **0 to destroy** |

Every replacement or destroy is stop S7.

The orchestrator then reviews the summaries and you sign the checksums (G-F2). Applying set 1 is
your step, after G-F2. **The temporary loader credentials are created only after the data apply
has created the loader role, and only after the load gate is approved (H14-26(e)).**
