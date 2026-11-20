# Review R-DP3B2 (code-reviewer, read-only), 2026-11-19

Archived by the orchestrator from the reviewer's hand-back. This is an AI verdict, not human acceptance.

**Verdict: APPROVE.** Three NOTEs and one cosmetic point; none blocks Phase 5.

The reviewer relied on the orchestrator's check: exit 0, ER 589, marker `ed34fd76…5d6c`.

## Agent report (DP3-B2, build-engineer), summarized

- **17 `ANTHROPIC_*` variables found** in the 2.75.0 jars with `javap` (`System.getenv` calls) and blanked in forked tests.
  - `ANTHROPIC_CONFIG_DIR` is set to `/dev/null/scholarchain-no-anthropic`, because an empty value is not treated as unset.
  - `ANTHROPIC_LOG` and the OpenTelemetry variables are deliberately inherited, since they are not credentials.
- **Enforcement.** A fixed `anthropicIsolationFloor` in `BuildPolicy`, enforced by `checkTestIsolation`.
- **Comment corrected.**
- **Checks.** `verifyBuildPolicy` OK; `entityResolution/test` 589.
- **Guard block.** One `javap|sed` pipeline was blocked by the guard, a B10-like false positive. It was not retried.

## Verified

- **Blanked and enforced.** All 17 entries are blanked (`build.sbt:131-147`) and match the floor (`BuildPolicy.scala:168-187`). Removing or changing one fails `checkTestIsolation`, so `verifyBuildPolicy`, and therefore `check`, fails. This is reasoned from the code; no negative run was observed.
- **Coverage.** Every non-root project is covered (`ScopeFilter(inAnyProject)`), and the AWS entries are still required.
- **Safe values.** The `/dev/null` path fails closed. No secret values are involved.
- **Comment and scope.** The comment is accurate, and nothing is out of scope.

## NOTEs

- **NOTE-1.** Whether the variable scan is complete after the guard-blocked pipeline is unverified.
- **NOTE-2.** JVM system properties may take precedence over environment variables, for example `-Danthropic.apiKey` through an inherited `JAVA_TOOL_OPTIONS`. Unverified, and the AWS SDK has the same gap, which predates this change. **Orchestrator:** deferred. It is not a Phase 5 blocker; it is listed for a later build-engineer hardening.
- **NOTE-3.** A `fromEnv` client with an empty key could still make an unauthenticated request; no credential is exposed. **Orchestrator: added to ER-G1 as an explicit rule.** Offline tests inject a fake client or transport and never call `fromEnv`.
- **Cosmetic.** The antecedent of "they" at `build.sbt:104-105` is unclear.
