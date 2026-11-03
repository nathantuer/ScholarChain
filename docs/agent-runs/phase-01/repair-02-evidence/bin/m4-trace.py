#!/usr/bin/env python3
"""M4 traceability check (read-only). Approximates Claude Code file-rule matching for project
settings: '/x' is anchored at the project root, '*' matches within one path segment, '**' matches
any depth, evaluation order deny > ask > allow. Only Edit(...) rules are considered, because this
Claude Code build ignores Write(path) rules in file permission checks.
Usage: m4-trace.py <settings.json>"""
import json, re, sys

def rx(pat):
    # '/x' = project root; './x' = session cwd, which is the project root when Claude Code is
    # started there (the case for this repository).
    assert pat.startswith("/") or pat.startswith("./"), pat
    p = pat[1:] if pat.startswith("/") else pat[2:]
    out, i = "", 0
    while i < len(p):
        if p.startswith("**/", i):
            out += "(?:.*/)?"; i += 3
        elif p.startswith("**", i):
            out += ".*"; i += 2
        elif p[i] == "*":
            out += "[^/]*"; i += 1
        elif p[i] == "?":
            out += "[^/]"; i += 1
        else:
            out += re.escape(p[i]); i += 1
    return re.compile("^" + out + "$")

s = json.load(open(sys.argv[1]))["permissions"]
def rules(kind):
    return [(r, rx(r[5:-1])) for r in s.get(kind, [])
            if (r.startswith("Edit(/") or r.startswith("Edit(./")) and r.endswith(")")]
deny, ask, allow = rules("deny"), rules("ask"), rules("allow")
other_file_rules = [r for k in ("allow", "ask", "deny") for r in s.get(k, [])
                    if re.match(r"^(Write|NotebookEdit|MultiEdit)\(", r)]

def decide(path):
    for kind, rs in (("deny", deny), ("ask", ask), ("allow", allow)):
        for r, c in rs:
            if c.match(path):
                return kind, r
    return "prompt(default)", "-"

# (path, expected decision, owner per docs/agents.md section 3)
CASES = [
    ("build.sbt", "allow", "build-engineer"),
    ("project/Versions.scala", "allow", "build-engineer (structure) / dependency-updater (values, P5)"),
    ("project/plugins.sbt", "allow", "build-engineer / dependency-updater (P5)"),
    ("project/target/x.class", "prompt(default)", "unowned build output (3.1)"),
    ("project/project/x", "prompt(default)", "unowned build output (3.1)"),
    (".scalafmt.conf", "allow", "build-engineer"),
    ("docker-compose.yml", "allow", "build-engineer"),
    ("compose.dev.yaml", "allow", "build-engineer"),
    ("docker-compose.override.yaml", "allow", "build-engineer"),
    ("compose.yml", "allow", "build-engineer"),
    ("sub/docker-compose.yml", "prompt(default)", "unmapped (compose files are root-only, 3.1)"),
    ("docker/Dockerfile", "allow", "build-engineer"),
    (".gitignore", "allow", "build-engineer"),
    ("modules/core/src/main/scala/A.scala", "allow", "domain-engineer"),
    ("datasets/manifest.json", "allow", "dataset-engineer"),
    ("modules/hadoop/src/main/scala/J.scala", "allow", "hadoop-engineer"),
    ("modules/entity-resolution/src/main/scala/M.scala", "allow", "entity-resolution-engineer"),
    ("modules/entity-resolution/src/test/resources/gold-set/eval/c.csv", "allow", "entity-resolution-engineer"),
    ("modules/entity-resolution/src/test/resources/gold-set/labels/a.csv", "ask", "human (P13)"),
    ("modules/entity-resolution/gold-set/labels/a.csv", "ask", "human (P13)"),
    ("modules/spark/src/main/scala/G.scala", "allow", "spark-engineer"),
    ("modules/storage/src/main/scala/S.scala", "allow", "storage-engineer"),
    ("modules/rag/src/main/scala/R.scala", "allow", "rag-engineer"),
    ("prompts/runtime/answer.txt", "allow", "rag-engineer"),
    ("prompts/schemas/claim.json", "allow", "rag-engineer"),
    ("prompts/other/x.txt", "prompt(default)", "unmapped"),
    ("modules/services/openapi.yaml", "allow", "service-engineer"),
    ("tests/probe/X.scala", "allow", "test-engineer"),
    ("infra/terraform/main.tf", "allow", "infra-engineer"),
    ("infra/other/x", "prompt(default)", "unmapped"),
    ("scripts/deploy.sh", "allow", "infra-engineer"),
    (".github/workflows/ci.yml", "allow", "infra-engineer"),
    (".github/CODEOWNERS", "prompt(default)", "unmapped"),
    ("releases/v1.md", "allow", "deploy-engineer"),
    ("experiments/e1/manifest.json", "allow", "experiment-engineer"),
    ("load-tests/plan.md", "allow", "experiment-engineer"),
    ("README.md", "allow", "documentation-engineer"),
    ("docs/architecture.md", "allow", "documentation-engineer"),
    ("reports/final.md", "allow", "documentation-engineer"),
    ("docs/incidents/2026-11-01.md", "allow", "incident-responder"),
    ("docs/agent-runs/phase-01/repair-02.md", "allow", "human-owned; orchestrator assembles reports (D3)"),
    ("CLAUDE.md", "prompt(default)", "factory-engineer (constitutional)"),
    ("docs/agents.md", "ask", "factory-engineer (constitutional)"),
    (".claude/settings.json", "prompt(default)", "factory-engineer (constitutional)"),
    (".claude/agents/test-engineer.md", "prompt(default)", "factory-engineer (constitutional)"),
    (".claude/hooks/guard-dangerous.sh", "prompt(default)", "factory-engineer (constitutional)"),
    (".claude/commands/deploy.md", "prompt(default)", "factory-engineer (constitutional)"),
    (".mcp.json", "prompt(default)", "factory-engineer (constitutional)"),
    (".claude/.last-test-run", "deny", "nobody (markTestRun only, D4)"),
    (".claude/settings.local.json", "deny", "nobody (P13)"),
    ("notes.txt", "prompt(default)", "unmapped"),
    ("src/main/scala/X.scala", "prompt(default)", "unmapped"),
    ("modules/other/x.scala", "prompt(default)", "unmapped"),
]
bad = 0
print("allow Edit rules: %d; ask Edit rules: %d; deny Edit rules: %d" % (len(allow), len(ask), len(deny)))
print("non-Edit file rules (inert in this Claude Code build):", other_file_rules)
for path, want, owner in CASES:
    got, rule = decide(path)
    ok = got == want
    bad += 0 if ok else 1
    print("%s\t%-16s %-70s via %-58s owner: %s" % ("PASS" if ok else "FAIL", got, path, rule, owner))
# Every allow rule must be exercised by at least one owned path above.
used = {decide(p)[1] for p, _, _ in CASES}
for r, _ in allow:
    if r not in used:
        # shadowed by another allow rule earlier in the list is acceptable only if documented
        print("NOTE\tallow rule not the first match for any case: %s" % r)
print("(docs/incidents/** and docs/agent-runs/** are also matched by docs/**; they are listed separately so each owner row has its own rule)")
print("SUMMARY: %d case(s) failed" % bad)
sys.exit(1 if bad else 0)
