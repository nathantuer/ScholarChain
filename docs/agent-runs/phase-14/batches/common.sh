# shellcheck shell=bash
# Phase 14 option F batch helpers (H14-44, hardened under H14-45). Sourced by the batch scripts with
# bash 4+ (/usr/local/bin/bash 5.3 here); never run on its own. Written by the orchestrator, run only
# by the human.
#
# Before every apply, gate():
#   (1) the saved plan's sha256 is computed once, and apply_saved re-checks it just before the apply;
#   (2) binding: main checkout HEAD = commit B, with infra, scripts and source identical; the clone
#       is at commit B;
#   (3) account and region: the plan.sh record (when the root has one) names commit B, us-east-2, the
#       caller's own account (compared without printing it), and the same sha256. The plan's provider
#       region constant is us-east-2;
#   (4) scope: an exact allow-list of type:action pairs and a change-count range;
#   (5) root-specific content checks: IAM trust and policy deltas, instance size, public IP, IMDSv2,
#       task counts, image tag, public IP of tasks.
# Every failure stops before the apply (fail closed). Deadlines are absolute UTC times (they are
# correct across midnight). Success markers carry the W4 epoch and the producer's run start, and a
# consumer accepts only markers written by a producer run that started after W4 opened and after the
# marker file it replaced was removed.
set -euo pipefail
[ "${BASH_VERSINFO[0]}" -ge 4 ] || { echo "needs bash 4+ (use /usr/local/bin/bash)" >&2; exit 1; }
export AWS_REGION=us-east-2 AWS_PAGER=""
REPO=~/ScholarChain
CLONE=~/sc-b-a51883b
PRIV=~/ScholarChain-private
P=$PRIV/plans/phase-14
C=~/.scholarchain/course.tfvars
T=~/.scholarchain/trusted-principal.tfvars
F=$PRIV/phase14-f.tfvars
CR=${CR:-$PRIV/p14-creds}   # batch 2 uses its own file (p14-creds-ingest) so parallel writes never collide
CONF=$PRIV/phase14-load.conf
SHA=a51883b2acb37ae7a82009784fcd64ba13aee22d
G=run1:5a1e3c00-0000-4000-8000-00000000e301
JAR=$CLONE/modules/services/target/scala-3.3.9/scholarchain-services-0.1.0-SNAPSHOT.jar
STOP_BY=2026-11-30T07:30:00Z
W4_OPEN_EPOCH=1796009747          # 2026-11-30T03:35:47Z
HARD_TEARDOWN=2026-11-30T08:15:00Z # 02:15 CST (moved under H14-52/H14-53)
RUN_START=$(date +%s)

say() { printf '\n=== [%s] %s\n' "$(date '+%H:%M:%S')" "$*"; }
die() { printf '\n!!! [%s] STOP: %b\n' "$(date '+%H:%M:%S')" "$*" >&2; exit 1; }
mask() { sed -E 's/[0-9]{12}/<acct>/g'; }
tf() { terraform -chdir="$REPO/infra/terraform/$1" "${@:2}"; }
out() { tf "$1" output -raw "$2"; }
epoch() { date -j -u -f '%Y-%m-%dT%H:%M:%SZ' "$1" +%s; }
deadline() { [ "$(date +%s)" -lt "$(epoch "$1")" ] || die "deadline $1 passed: $2"; }   # fail closed
before() { [ "$(date +%s)" -lt "$(epoch "$1")" ]; }
# Teardown batches set P14_TEARDOWN=1: the teardown itself must be able to run after the deadline.
[ "${P14_TEARDOWN:-0}" = 1 ] || deadline "$HARD_TEARDOWN" "hard teardown time reached; no batch may start or continue"

# Success markers: a fresh file per producer run, never reused.
unmark() { rm -f "$PRIV/$1.ok"; }
mark() { printf 'w4=%s\nrun-start=%s\nwritten=%s\n' "$W4_OPEN_EPOCH" "$RUN_START" "$(date +%s)" > "$PRIV/$1.ok"; }
fresh_mark() {  # <name>: exists, written in this window by a run that started after W4 opened
  local f="$PRIV/$1.ok" w rs
  [ -f "$f" ] || return 1
  w=$(sed -n 's/^w4=//p' "$f"); rs=$(sed -n 's/^run-start=//p' "$f")
  [ "$w" = "$W4_OPEN_EPOCH" ] && [ -n "$rs" ] && [ "$rs" -ge "$W4_OPEN_EPOCH" ]
}

ACCT=$(aws sts get-caller-identity --query Account --output text)   # kept in memory, never printed
[[ "$ACCT" =~ ^[0-9]{12}$ ]] || die "cannot read the caller account"

check_binding() {
  ( cd "$REPO" && [ "$(git rev-parse HEAD)" = "$SHA" ] && git diff --quiet "$SHA" -- infra/terraform scripts \
    && [ -z "$(git status --porcelain=v1 --untracked-files=all -- infra/terraform scripts modules tests project build.sbt)" ] ) \
    || die "main checkout infra/scripts/source differ from $SHA"
  ( cd "$CLONE" && [ "$(git rev-parse HEAD)" = "$SHA" ] ) || die "clone HEAD is not $SHA"
  [ -f "$JAR" ] || die "services jar missing: $JAR"
}

# Temporary role credentials into the private file (never printed). <profile> <data output name>
p14_assume() {
  local arn creds; arn=$(out data "$2")
  creds=$(aws sts assume-role --role-arn "$arn" --role-session-name "sc-p14-$1" --duration-seconds 3600 \
    --query 'Credentials.[AccessKeyId,SecretAccessKey,SessionToken]' --output text)
  ( umask 077; touch "$CR" )
  set -- "$1" $creds
  AWS_SHARED_CREDENTIALS_FILE="$CR" aws configure set aws_access_key_id "$2" --profile "$1"
  AWS_SHARED_CREDENTIALS_FILE="$CR" aws configure set aws_secret_access_key "$3" --profile "$1"
  AWS_SHARED_CREDENTIALS_FILE="$CR" aws configure set aws_session_token "$4" --profile "$1"
  AWS_SHARED_CREDENTIALS_FILE="$CR" AWS_CONFIG_FILE=/dev/null aws sts get-caller-identity --profile "$1" --query Arn --output text | mask
}
# H14-53: no DEBUG wire or header logging (it printed session tokens): a private logback config.
LOGBACK=$PRIV/p14-logback.xml
[ -f "$LOGBACK" ] || ( umask 077; cat > "$LOGBACK" <<'XML'
<configuration>
  <appender name="ERR" class="ch.qos.logback.core.ConsoleAppender"><target>System.err</target>
    <encoder><pattern>%d{HH:mm:ss} %-5level %logger{20} - %msg%n</pattern></encoder></appender>
  <logger name="org.apache.http" level="WARN"/>
  <logger name="software.amazon.awssdk" level="WARN"/>
  <root level="INFO"><appender-ref ref="ERR"/></root>
</configuration>
XML
)
JOPTS=(-Dlogback.configurationFile="$LOGBACK")
run_s() { AWS_SHARED_CREDENTIALS_FILE="$CR" java "${JOPTS[@]}" -cp "$JAR" scholarchain.storage.cli.StorageLoadMain "$@"; }
run_r() { AWS_SHARED_CREDENTIALS_FILE="$CR" java "${JOPTS[@]}" -cp "$JAR" scholarchain.rag.cli.RagCorpusMain "$@"; }

# ---- plan gates ---------------------------------------------------------------------------------
PJ=""   # JSON of the plan under review
load_plan() { PJ=$(tf "$1" show -json "$2"); }
jqp() { jq -r "$@" <<<"$PJ"; }

# Scope: an exact type:action allow-list (actions joined with +) and a change-count range.
conform() {  # <root> <allow regex> <min> <max>
  local rows n bad
  rows=$(jqp '.resource_changes[] | select(.change.actions != ["no-op"] and .change.actions != ["read"]) | "\(.type):\(.change.actions|join("+")) \(.address)"')
  n=$(printf '%s\n' "$rows" | grep -c . || true)
  bad=$(printf '%s\n' "$rows" | grep . | grep -Ev "^($2) " || true)
  printf '%s\n' "$rows" | mask | sed 's/^/    /'
  [ -z "$bad" ] || die "$1 plan has changes outside the approved scope:\n$bad"
  [ "$n" -ge "$3" ] && [ "$n" -le "$4" ] || die "$1 plan changes $n resources, approved range $3-$4"
}

# Account, region, commit and checksum. <plan file> <has plan.sh record: yes|no>
bind_plan() {
  local pf=$1 sum rec r
  sum=$(shasum -a 256 "$pf" | awk '{print $1}')
  r=$(jqp '.configuration.provider_config.aws.expressions.region.constant_value // empty')
  [ "$r" = us-east-2 ] || die "plan provider region is '$r', not us-east-2"
  if [ "$2" = yes ]; then
    rec="${pf%.tfplan}.plan-record.txt"; [ -f "$rec" ] || die "plan record missing: $rec"
    grep -qx "plan-sha256=$sum" "$rec" || die "plan record checksum differs from the saved plan"
    grep -qx "commit-sha=$SHA" "$rec" || die "plan record commit is not $SHA"
    grep -qx "region=us-east-2" "$rec" || die "plan record region is not us-east-2"
    grep -qx "target-account=$ACCT" "$rec" || die "plan record account differs from the caller account"
    grep -Eq '^counts .* destroy=0 ' "$rec" || [ "${ALLOW_DESTROY:-0}" = 1 ] || die "plan record shows destroys"
  fi
  # every ARN in the planned values names this account (or none) and us-east-2 (or a global service)
  jqp '[.. | strings | select(test("^arn:aws:"))] | .[]' | awk -F: -v a="$ACCT" '($5!="" && $5!=a && $5!="aws") {print "foreign account in " $3}; ($4!="" && $4!="us-east-2" && $3!="bedrock") {print "region " $4 " in " $3}' | sort -u > "$PRIV/.bind-check"
  [ ! -s "$PRIV/.bind-check" ] || die "plan names other accounts or regions:\n$(cat "$PRIV/.bind-check")"
  echo "    BOUND: commit $SHA, us-east-2, caller account, sha256 $sum"
  GATED_SUM=$sum
}

check_loader_host_create() {
  [ "$(jqp '[.resource_changes[] | select(.type=="aws_instance")] | length')" = 1 ] || die "loader host: not exactly one instance"
  jqp '.resource_changes[] | select(.type=="aws_instance") | .change.after | "\(.instance_type) \(.associate_public_ip_address) \(.metadata_options[0].http_tokens) \(.root_block_device[0].encrypted) \(.instance_initiated_shutdown_behavior)"' \
    | grep -qx 't4g.micro false required true terminate' || die "loader host: size/public IP/IMDSv2/encryption/self-terminate not as approved"
  jqp '.resource_changes[] | select(.type=="aws_iam_role") | .change.after.assume_role_policy' | jq -r '.Statement[] | "\(.Effect) \(.Principal.Service) \(.Action)"' \
    | grep -qx 'Allow ec2.amazonaws.com sts:AssumeRole' || die "loader host: role trust is not EC2-only"
  jqp '.resource_changes[] | select(.type=="aws_iam_role_policy_attachment") | .change.after.policy_arn' \
    | grep -qx 'arn:aws:iam::aws:policy/AmazonSSMManagedInstanceCore' || die "loader host: attachment is not only AmazonSSMManagedInstanceCore"
  echo "    CONTENT OK: one t4g.micro, no public IP, IMDSv2 required, encrypted, self-terminating; EC2-only trust; SSM core policy only"
}

check_identity_replan() {  # <cluster resource id>: only adds neptune-db:ReadDataViaQuery on this cluster
  local bad
  bad=$(jqp --arg nr "$1" --arg a "$ACCT" '
    .resource_changes[] | select(.type=="aws_iam_role_policy" and .change.actions==["update"]) |
    (.change.before.policy|fromjson|[.Statement[]|.Action|if type=="array" then .[] else . end]|unique) as $b |
    (.change.after.policy // "null" | if .=="null" then error("unknown after") else fromjson end) as $aft |
    ([$aft.Statement[]|.Action|if type=="array" then .[] else . end]|unique) as $an |
    ([$aft.Statement[]|select((.Action|tostring)|test("neptune-db"))|.Resource|if type=="array" then .[] else . end]|unique) as $nres |
    if (($an - $b) - ["neptune-db:ReadDataViaQuery"] | length) > 0 then "\(.address): adds \(($an-$b)-["neptune-db:ReadDataViaQuery"])"
    elif (($b - $an) | length) > 0 then "\(.address): removes \($b-$an)"
    elif ($nres - ["arn:aws:neptune-db:us-east-2:\($a):\($nr)/*"] | length) > 0 then "\(.address): neptune resource outside this cluster"
    else empty end' 2>&1)
  [ -z "$bad" ] || die "identity re-plan IAM delta not as approved:\n$(printf '%s' "$bad" | mask)"
  echo "    CONTENT OK: task policies only gain neptune-db:ReadDataViaQuery on this cluster; nothing removed"
}

check_runtime() {
  local n0 img pub
  n0=$(jqp '[.resource_changes[] | select(.type=="aws_ecs_service") | .change.after.desired_count] | unique | tostring')
  [ "$n0" = "[0]" ] || die "runtime: desired counts are $n0, approved [0]"
  [ "$(jqp '[.resource_changes[] | select(.type=="aws_ecs_service")] | length')" = 6 ] || die "runtime: not exactly six services"
  pub=$(jqp '[.resource_changes[] | select(.type=="aws_ecs_service") | .change.after.network_configuration[0].assign_public_ip] | unique | tostring')
  [ "$pub" = "[false]" ] || die "runtime: tasks would get public IPs ($pub)"
  local ntd known unknown v refs
  ntd=$(jqp '[.resource_changes[] | select(.type=="aws_ecs_task_definition")] | length')
  [ "$ntd" = 6 ] || die "runtime: not exactly six task definitions ($ntd)"
  known=$(jqp '[.resource_changes[] | select(.type=="aws_ecs_task_definition") | select(.change.after.container_definitions != null)] | length')
  unknown=$(jqp '[.resource_changes[] | select(.type=="aws_ecs_task_definition") | select(.change.after.container_definitions == null and .change.after_unknown.container_definitions == true)] | length')
  if [ "$known" = 6 ]; then
    img=$(jqp '[.resource_changes[] | select(.type=="aws_ecs_task_definition") | .change.after.container_definitions | fromjson | .[].image | split(":") | last] | unique | tostring')
    [ "$img" = "[\"$SHA\"]" ] || die "runtime: task images are not tagged $SHA ($img)"
    echo "    image tags known at plan time: $img"
  elif [ "$unknown" = 6 ]; then
    # H14-54: the image is "<ECR repository_url>:<var.image_tag>" and the repository is created by
    # the same run, so container_definitions is unknown in the plan. Equivalent checks, fail closed:
    v=$(jqp '.variables.image_tag.value // empty')
    [ "$v" = "$SHA" ] || die "runtime: plan variable image_tag is '$v', not $SHA"
    refs=$(jqp '[.configuration.root_module.resources[] | select(.type=="aws_ecs_task_definition") | .expressions.container_definitions.references[]] | unique | join(" ")')
    [[ " $refs " == *" var.image_tag "* && " $refs " == *" aws_ecr_repository.services.repository_url "* ]] || die "runtime: container image is not built from the ECR repository and var.image_tag ($refs)"
    grep -Fq 'image                  = "${aws_ecr_repository.services.repository_url}:${var.image_tag}"' "$REPO/infra/terraform/runtime/ecs.tf" || die "runtime: ecs.tf image expression differs from the reviewed commit"
    echo "    image values unknown at plan time (new ECR URL): plan variable image_tag = $SHA; expression repository_url:var.image_tag (ecs.tf, commit-bound); deploy.sh re-checks each registered revision's image and git-sha label"
  else
    die "runtime: container definitions partly known ($known) and partly unknown ($unknown)"
  fi
  echo "    CONTENT OK: six services at desired 0, no public IP, six task definitions tagged $SHA"
}

# plan.sh for a root; prints the newest plan file of that root. <root> [extra plan.sh args...]
plan_root() {
  local r=$1; shift
  ( cd "$REPO" && scripts/plan.sh --root "$r" --plans-dir "$P" --var-file "$C" --var-file "$T" --var-file "$F" "$@" ) 2>&1 \
    | tee "$P/plan-$r-$(date +%H%M%S).log" | mask | grep -E 'STEP plan|Plan:|No changes|PLAN-SHA256|STEP .* FAIL|RESULT' >&2 \
    || { echo "!!! plan.sh for $r failed (see $P/plan-$r-*.log)" >&2; return 1; }
  ls -t "$P"/"$r"-*.tfplan | head -1
}

apply_saved() {  # <root> <plan file>: only the exact plan that passed the gate
  [ -n "${GATED_SUM:-}" ] || die "apply without a gate"
  [ "$(shasum -a 256 "$2" | awk '{print $1}')" = "$GATED_SUM" ] || die "plan file changed after the gate"
  say "apply $1 $(basename "$2") sha256 $GATED_SUM"
  tf "$1" apply -input=false "$2" 2>&1 | tee "$P/apply-$1-$(date +%H%M%S).log" | mask | grep -E 'Apply complete|Destroy complete|Error|error:'
  GATED_SUM=""
}
