# Commit B: commands for the human (validated by full check 4, inputs f7d4cf21…, and R-P14-3c APPROVE)

Commit B is the reviewed code checkpoint. If option F proceeds, it is also the deployment commit
(image tag = commit B SHA). Git is human-only, with no AI trailers. Run from `~/ScholarChain`, at
HEAD `58399dc`.

```sh
cd ~/ScholarChain
git rev-parse HEAD     # expect 58399dcec61c496b9a8b445b72749b238e5df97d

git add -- \
  infra/terraform/COSTS.md infra/terraform/PLANNING.md infra/terraform/README.md \
  infra/terraform/network/endpoints.tf infra/terraform/network/outputs.tf \
  infra/terraform/network/security-groups.tf infra/terraform/network/variables.tf \
  infra/terraform/loader-host/.terraform.lock.hcl infra/terraform/loader-host/ec2.tf \
  infra/terraform/loader-host/iam.tf infra/terraform/loader-host/main.tf \
  infra/terraform/loader-host/outputs.tf infra/terraform/loader-host/user-data.sh.tftpl \
  infra/terraform/loader-host/variables.tf infra/terraform/loader-host/versions.tf \
  modules/services/src/main/resources/scholarchain/services/application.aws.conf \
  modules/services/src/test/scala/scholarchain/services/AwsBackingSuite.scala \
  scripts/check.sh scripts/smoke-test.sh \
  tests/src/test/scala/scholarchain/tests/infra/P13ScriptsSuite.scala \
  tests/src/test/scala/scholarchain/tests/infra/P13TerraformSuite.scala \
  tests/src/test/scala/scholarchain/tests/infra/TerraformSourceSuite.scala \
  tests/src/test/scala/scholarchain/tests/services/P13AwsCompositionSuite.scala \
  tests/src/test/scala/scholarchain/tests/infra/LoaderHostSourceSuite.scala \
  tests/src/test/scala/scholarchain/tests/infra/LoaderHostSsmSuite.scala \
  tests/src/test/scala/scholarchain/tests/infra/SmokeTestArgumentsSuite.scala \
  docs/agent-runs/evidence-index.md docs/agent-runs/phase-14

git status --porcelain=v1                        # expect only: ?? docs/autograder-repair-backlog.md
git diff --cached --name-only | grep -v '^docs/agent-runs/' | wc -l    # expect 25
git diff --cached --name-only | grep -E '\.terraform/|tfstate|autograder'   # expect nothing

# staged security checks: each should print nothing (review any 12-digit/email hit by eye)
git diff --cached --name-only | grep -Ei '(^|/)\.env|tfstate|tfvars$|\.pem$|\.key$|credentials|secrets/'
git diff --cached -U0 | grep -E '^\+' | grep -E 'AKIA[0-9A-Z]{16}|ASIA[0-9A-Z]{16}|aws_secret_access_key|BEGIN [A-Z ]*PRIVATE KEY|sk-ant-|xox[bp]-'
git diff --cached -U0 | grep -E '^\+' | grep -Eo '\b[0-9]{12}\b' | sort -u
git diff --cached -U0 | grep -E '^\+' | grep -Eo '[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[a-z]{2,}' | sort -u
git diff --cached -U0 | grep -E '^\+' | grep -Ei 'arn:aws:[a-z0-9-]+:[a-z0-9-]*:[0-9]{12}'

git commit -F - <<'MSG'
phase-14 infra-engineer, service-engineer, test-engineer: loader host, live config, smoke-test validation

Locally validated (full check 4 EXIT=0, 4585 tests, inputs f7d4cf21) and reviewed
(R-P14-3a APPROVE for the loader host's security; R-P14-3b REQUEST-CHANGES, then
R-P14-3c APPROVE). Nothing in this commit has been deployed.

- infra-engineer: SSM-only loader host for Neptune port forwarding (new loader-host
  root: no inbound rules, no public IP, IMDSv2, encrypted volume, self-terminates after
  120 min); gated network flag and SSM endpoint allow-list; whole-string validation of
  smoke-test arguments (R-P14-2 mi2); check.sh root list
- service-engineer: deployed config switched to live synthesis (Claude Haiku 4.5 US
  inference profile) and semantic retrieval (researcher-profile-v1); effective output
  bound 1024 (R-P14-3b MA1); corrected timeout comments
- test-engineer: smoke-test hostile-argument suite, loader-host and SSM pins, live
  config pins, 13-root lists
- docs/agent-runs: decisions H14-22..H14-30, surveys, reports, reviews, full checks 3-4,
  option F/P plans, evidence index

Open and disclosed: live Bedrock, S3 Vectors, Neptune and deployment never exercised;
ER v2 regeneration not done; R-P14-3c m1-r, m2, n1; R-P14-3a F1 (marker relevance gap);
bedrock.max-tokens is not read (rag-engineer follow-up).
MSG

git rev-parse HEAD
git log -1 --format=%B | grep -ci 'co-authored-by'   # expect 0
git push origin main
```

The orchestrator keeps writing to `docs/agent-runs/phase-14/` (the decision register). Files changed
after you stage will show as modified; that is expected, and they go into the closing commit.
