# Draft work order F12-AG06 (factory-engineer): S3 Vectors destructive-operation guard self-test case

**DRAFT. Not dispatched. Requires separate human ratification (CLAUDE.md rule 8; G11-4; H12-C).**

## Finding

`docs/agent-runs/phase-11/reviews/R-P11-1A.md` F4 (AG-06): `.claude/hooks/guard-dangerous.sh` blocks
`delete-*`, `batch-delete-*`, `terminate-*`, `purge-*`, `deregister-*` words in Bash text containing `aws`
and in aws-api MCP input (about :599, :607-608), and `.claude/settings.json` denies
`aws s3vectors delete-vector-bucket`, `delete-index`, `delete-vectors` (about :183-185, :200). But
`.claude/hooks/guard-selftest.sh` has no s3vectors case (only `dynamodb delete-table` and
`emr terminate-clusters`, about :195-196), so a later regex edit could drop the hyphenated S3 Vectors
operations unnoticed.

## Proposed change (narrow)

Add synthetic PreToolUse self-test cases, never executing any command, asserting BLOCK for:
`aws s3vectors delete-index --index-name x`, `aws s3vectors delete-vector-bucket --vector-bucket-name x`,
`aws s3vectors delete-vectors --index-name x --keys k`, and the same operations as aws-api MCP
`call_aws` input; plus one ALLOW control for a read-only `aws s3vectors list-indexes`. No change to
`guard-dangerous.sh` or `settings.json`.

## Constraints

Only `.claude/hooks/guard-selftest.sh` (factory-engineer). Run the self-test and
`.claude/hooks/validate-agent-files.sh`; report the full diff for human ratification; the change takes
effect only after ratification and a session restart.
