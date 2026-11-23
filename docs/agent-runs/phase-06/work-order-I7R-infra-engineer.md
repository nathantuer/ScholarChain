# Work order I7R: infra-engineer, README fixes from review R-EMR

Budget: 10 minutes. Write `infra/terraform/README.md` only. No sbt, no Terraform, no AWS, no
scripts, no Git writes.

1. **Finding 5a:** line ~9 says "Every other command in sections 3 and 6 is run by the human". That
   contradicts §3.1 ("agents may also run it") and the read-only checks in §3.5 and §6.3. Reword:
   every mutating or paid command (upload, apply, destroy, bucket emptying) is the human's; the
   read-only checks may also be run by agents.
2. **Finding 5b:** the heading at line ~150 says "(verified by reading the code, not by a run)",
   while lines ~158-160 now say "Verified in run e301". Make the heading consistent.
3. **Finding 10:** wrap the over-long lines at ~9, ~194 and ~435 to 100 characters or fewer.

No trailing whitespace; no account ID. Report with the `docs/agents.md` §7 contract.
