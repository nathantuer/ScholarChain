#!/usr/bin/env bash
# deploy.sh: build, push and roll out the ScholarChain services image to the ECS services of one
# environment (ScholarChain, Phase 12, work order I12-3).
#
# Executed only by deploy-engineer or the human, after a recorded human approval
# (docs/agents.md sections 3.3 and 5; the guard blocks every other agent from running it).
# It NEVER runs Terraform: infrastructure (cluster, services, roles, endpoints, ingress) must
# already exist through the human's reviewed apply of `network`, `identity` and `runtime` (D2, P12).
#
# Usage:
#   scripts/deploy.sh --environment course --git-sha <40-hex HEAD sha> \
#     --desired-counts query-api=1,query-worker=1,jobs-api=1,evidence-api=1,graph-api=1,explain-api=1 \
#     --approval-ref <recorded approval> --runtime-plan-sha256 <64-hex PLAN-SHA256> \
#     [--stability-timeout-seconds 900] [--scan-timeout-seconds 300] [--allow-critical-findings] \
#     [--allow-unscanned-image <recorded approval>] [--record-file <file>] [--dry-run]
#
# --desired-counts names all six roles explicitly, each 0..2 (P8: more needs human thresholds).
# --approval-ref and --allow-unscanned-image name existing files under docs/agent-runs/
# (scripts/lib/common.sh).
# --runtime-plan-sha256 is the PLAN-SHA256 (plan.sh) of the reviewed `runtime` plan that the human
# applied with image_tag = --git-sha (HD-16). The approval file must contain that checksum and the
# full --git-sha verbatim (work order I13-2: an approval bound to the plan and the commit; the file
# is searched, never printed). Approved path (infra/terraform/README.md section 15.5): package.sh,
# then the human's reviewed `runtime` plan.sh and apply with image_tag (desired counts 0), then
# this script.
#
# Steps (markers `STEP <name> BEGIN|OK|SKIP|FAIL`), each printed before it changes anything:
#   arguments           validates the arguments; the approval file names the plan checksum and
#                       the Git SHA (exit 3 otherwise).
#   source-tree         refuses (exit 3) a dirty tree and a --git-sha that is not HEAD. The one
#                       accepted status entry is the approval file itself, untracked, at the
#                       --approval-ref path (IN14-1: the approval names the commit, so it cannot
#                       be inside it). `git status --porcelain=v1 -z --untracked-files=all` must
#                       print nothing, or exactly `?? <approval-ref>`; any tracked change (the
#                       approval file too), rename, second untracked entry, folder entry or other
#                       path refuses (sc_tree_check, scripts/lib/common.sh;
#                       --untracked-files=all is required so git names the file, not its folder).
#                       Prints approval-state=untracked|tracked-clean and approval-sha256 on the
#                       STEP OK line; the record repeats both. The human commits the approval
#                       afterwards with the phase evidence; its SHA-256 must equal the record.
#   prerequisite-swo1   SWO-1 (the services `aws` backend, Sv13-1) is implemented in this commit:
#                       the Phase 10 refusal "backend aws is not wired" is absent from
#                       modules/services/src/main, and the deployed configuration source
#                       (modules/services/src/main/resources/scholarchain/services/
#                       application.aws.conf, staged in the image by build-engineer, B13-2)
#                       declares backend = "aws", keys-env = "SCHOLARCHAIN_API_KEY_HASHES" and
#                       credentials = "container". Otherwise exit 4. Local fakes are never
#                       deployed. The runtime readiness confirmation is checked per role in
#                       task-definitions (services_backend_ready).
#   tools               git, sbt, docker, aws, jq on PATH (a dry run checks jq only: it parses
#                       the placeholder task definition with jq; exit 4 without it).
#   aws-context         read-only: caller (redacted), the ECS cluster, the six services with their
#                       current task definition and desired count, the ECR repository URI.
#   prerequisite-endpoints  when any desired count is above 0: the VPC interface endpoints
#                       ecr.api, ecr.dkr, logs and secretsmanager exist and are available (the
#                       tasks have no other path to them, README section 13.3).
#   task-definitions    read-only, before build and push (review R-P13 m1: a refused deployment
#                       has built and pushed nothing). Per role: the current revision must
#                       already run <repository>:<git sha>, registered by the human's reviewed
#                       `runtime` apply with image_tag = the sha (HD-16, decided H12-E3:
#                       registration is Terraform-managed). Otherwise the step refuses with exit 4
#                       and names that apply. deploy.sh never registers a task definition.
#                       Sequence (I13-2, README section 15.5): package.sh; the human-reviewed
#                       `runtime` plan and apply with that image_tag and desired counts 0
#                       (registration needs no pushed image); then deploy.sh checks the
#                       revisions, builds, pushes by SHA, sets the desired counts and verifies.
#                       Readiness gate (SWO-1): for every role with a desired count above 0 the
#                       revision's docker label org.scholarchain.services-backend-ready must be
#                       "true" (the runtime variable services_backend_ready of that apply) and
#                       org.scholarchain.git-sha must equal --git-sha; otherwise exit 4.
#   build              `SCHOLARCHAIN_IMAGE_TAG=<git sha> sbt -batch dockerLocal` (local image
#                       scholarchain-services:<git sha>, B13-2), then the approval must still
#                       contain the plan checksum and the Git SHA, and the tree must still pass
#                       the source-tree rule with the approval file unchanged (same state and
#                       SHA-256; exit 3 otherwise); tag <repository>:<git sha>. No `latest`.
#   prerequisite-image  the image contains the deployed configuration at
#                       /app/config/application.conf with backend = "aws",
#                       keys-env = "SCHOLARCHAIN_API_KEY_HASHES" and credentials = "container"
#                       (read with docker create/cp; the file is never printed); the image
#                       architecture matches the task definition.
#   push                ECR login (password through standard input, never printed); push the Git
#                       SHA tag unless that immutable tag already exists; wait for the scan on push
#                       (bounded) and print the severity counts; IMAGE-DIGEST <sha256:...> of the
#                       pushed tag (ecr describe-images); CRITICAL findings fail unless
#                       --allow-critical-findings. A scan status FAILED or UNSUPPORTED_IMAGE (the
#                       image was not scanned) is refused (exit 3) unless
#                       --allow-unscanned-image <recorded approval> is given (review R-P12-1 n3);
#                       then the approval is printed and recorded with the deployment.
#   update-services     prints old and new task definition and desired count per role, then
#                       ecs update-service per role.
#   wait-stable         polls describe-services until every service has one deployment, rollout
#                       COMPLETED and running = desired; FAILED rollout (circuit breaker) fails;
#                       bounded by --stability-timeout-seconds (default 900, max 1800; exit 6).
#   verify              every service's task definition image tag equals the Git SHA, and every
#                       running task runs that task definition and image, and its image digest
#                       equals the pushed IMAGE-DIGEST.
#   record              DEPLOYED lines with the revision (task-definition ARN:revision), image,
#                       image digest, desired and running counts, the runtime plan checksum and the
#                       approval with approval-sha256 and approval-state (also written to
#                       --record-file when given; account redacted).
#
# --dry-run runs only the local checks (arguments, source tree, SWO-1 source check, jq present)
# and prints every other command without running it (no AWS, no docker, no sbt). A dry run assumes that the
# Terraform-registered revision already runs the target image <repository>:<git sha> (HD-16), so it
# takes the reuse branch of task-definitions and still prints the update-services, wait-stable,
# verify and record commands. It exits with the status of the first failing local check (still
# printing the commands), else 0.
#
# Exit status: 0 deployed and verified; 1 a command or verification failed; 2 usage error;
# 3 refused (dirty tree other than the untracked approval file, sha not HEAD, approval without the plan checksum or Git SHA, critical
# findings, unscanned image); 4 prerequisite not met (SWO-1 source, readiness label, image
# configuration, endpoints, tool, task definition: the current revision does not run
# <repository>:<git sha>; apply `runtime` with image_tag first, HD-16); 6 the stability or scan
# bound was reached.
#
# end of help

set -Eeuo pipefail
# shellcheck source=lib/common.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)/lib/common.sh"

readonly SERVICES_CONFIG_PATH="/app/config/application.conf"
# The Phase 10 refusal text: SWO-1 (Sv13-1) removed it; its return means the aws backend regressed.
readonly SWO1_REFUSAL="backend aws is not wired"
readonly DEPLOYED_CONFIG_SOURCE="modules/services/src/main/resources/scholarchain/services/application.aws.conf"
readonly READY_LABEL="org.scholarchain.services-backend-ready"
readonly SHA_LABEL="org.scholarchain.git-sha"
readonly REQUIRED_ENDPOINTS=(ecr.api ecr.dkr logs secretsmanager)

environment="" git_sha="" desired_arg="" approval="" record_file="" plan_sha=""
stability_s=900 scan_s=300 allow_critical=0 allow_unscanned=""
while [ "$#" -gt 0 ]; do
  case "$1" in
    --environment) sc_need_value "$@"; environment="$2"; shift 2 ;;
    --git-sha) sc_need_value "$@"; git_sha="$2"; shift 2 ;;
    --desired-counts) sc_need_value "$@"; desired_arg="$2"; shift 2 ;;
    --approval-ref) sc_need_value "$@"; approval="$2"; shift 2 ;;
    --runtime-plan-sha256) sc_need_value "$@"; plan_sha="$2"; shift 2 ;;
    --stability-timeout-seconds) sc_need_value "$@"; stability_s="$2"; shift 2 ;;
    --scan-timeout-seconds) sc_need_value "$@"; scan_s="$2"; shift 2 ;;
    --allow-critical-findings) allow_critical=1; shift ;;
    --allow-unscanned-image) sc_need_value "$@"; allow_unscanned="$2"; shift 2 ;;
    --record-file) sc_need_value "$@"; record_file="$2"; shift 2 ;;
    --dry-run) SC_DRY_RUN=1; shift ;;
    -h | --help) sc_usage; exit 0 ;;
    *) sc_usage_error "unknown argument: $1" ;;
  esac
done

# --- arguments --------------------------------------------------------------------------------
sc_step arguments
[ -n "$environment" ] || sc_usage_error "missing --environment"
[ -n "$git_sha" ] || sc_usage_error "missing --git-sha"
[ -n "$desired_arg" ] || sc_usage_error "missing --desired-counts (all six roles, explicit)"
[ -n "$approval" ] || sc_usage_error "missing --approval-ref"
[ -n "$plan_sha" ] || sc_usage_error "missing --runtime-plan-sha256 (PLAN-SHA256 of the reviewed runtime plan the human applied with image_tag = --git-sha)"
sc_check_environment "$environment"
sc_check_approval "$approval"
if [ -n "$allow_unscanned" ]; then sc_check_approval "$allow_unscanned" --allow-unscanned-image; fi
# R-P14-1 M1: sc_is_lower_hex checks the WHOLE value (exact length, 0-9 a-f only, so no newline);
# it decides. The line-oriented grep after it can no longer accept a value the whole-string check
# refused; it stays only as the anchor of the existing static test pin. Every value printed later
# in a STEP line or the record (environment, Git SHA, plan checksum, approval references) has
# passed a whole-string check here, before anything prints it.
sc_is_lower_hex "$git_sha" 40 && printf '%s' "$git_sha" | grep -Eq "$SC_SHA40_RE" || sc_usage_error "--git-sha must be the full 40-hex lowercase commit SHA"
sc_is_lower_hex "$plan_sha" 64 && printf '%s' "$plan_sha" | grep -Eq '^[0-9a-f]{64}$' || sc_usage_error "--runtime-plan-sha256 must be the 64-hex lowercase PLAN-SHA256"
# I13-2: the approval is bound to this plan and this commit, not only present. The file is searched
# with fixed strings and never printed (sc_approval_binding, scripts/lib/common.sh).
binding_rc=0
sc_approval_binding "$approval" "$plan_sha" "$git_sha" || binding_rc=$?
[ "$binding_rc" -eq 0 ] || sc_fail 3 "REFUSED: $SC_BINDING_REASON"
sc_is_int "$stability_s" && [ "$stability_s" -ge 60 ] && [ "$stability_s" -le 1800 ] || sc_usage_error "--stability-timeout-seconds must be 60..1800"
sc_is_int "$scan_s" && [ "$scan_s" -ge 30 ] && [ "$scan_s" -le 900 ] || sc_usage_error "--scan-timeout-seconds must be 30..900"
declare -A desired=()
IFS=',' read -r -a pairs <<< "$desired_arg"
for p in "${pairs[@]}"; do
  role="${p%%=*}" n="${p#*=}"
  [ "$role" != "$p" ] || sc_usage_error "--desired-counts entry '$p' is not role=count"
  sc_is_role "$role" || sc_usage_error "--desired-counts: unknown role '$role'"
  [ -z "${desired[$role]+x}" ] || sc_usage_error "--desired-counts names $role twice"
  sc_is_int "$n" && [ "$n" -le 2 ] || sc_usage_error "--desired-counts: $role=$n is not 0..2 (P8)"
  desired[$role]="$n"
done
any_running=0
for role in "${SC_ROLES[@]}"; do
  [ -n "${desired[$role]+x}" ] || sc_usage_error "--desired-counts must name every role; missing $role"
  if [ "${desired[$role]}" -gt 0 ]; then any_running=1; fi
done
cluster=$(sc_cluster_name "$environment")
repo_name=$(sc_repo_name "$environment")
sc_ok "environment=$environment cluster=$cluster repository=$repo_name git-sha=$git_sha approval=$approval runtime-plan-sha256=$plan_sha"

first_local_failure=0
# Under --dry-run a failing local check is reported and the remaining commands are still printed.
local_check_failed() {
  local code="$1"
  shift
  if [ "$SC_DRY_RUN" -eq 1 ]; then
    printf 'STEP %s FAIL exit=%s %s\n' "$SC_STEP" "$code" "$*" | sc_redact
    if [ "$first_local_failure" -eq 0 ]; then first_local_failure="$code"; fi
    return 0
  fi
  sc_fail "$code" "$@"
}

# --- source-tree ------------------------------------------------------------------------------
sc_step source-tree "clean tree except the untracked approval file, and --git-sha = HEAD"
sc_require_tools git
# IN14-1 (P-A): the only accepted status entry is `?? <approval-ref>` (sc_tree_check,
# scripts/lib/common.sh: git status --porcelain=v1 -z --untracked-files=all).
head_sha=$(git -C "$SC_REPO_ROOT" rev-parse HEAD)
tree_ok=1 tree_rc=0 approval_state="" approval_sha256=""
sc_tree_check "$SC_REPO_ROOT" "$approval" || tree_rc=$?
if [ "$tree_rc" -ne 0 ]; then
  for e in ${SC_TREE_ENTRIES[@]+"${SC_TREE_ENTRIES[@]:0:20}"}; do printf 'PORCELAIN %q\n' "$e" | sc_redact; done
  if [ "$tree_rc" -eq 3 ]; then
    local_check_failed 3 "REFUSED: the source tree is dirty ($SC_TREE_COUNT entries above): $SC_TREE_REASON"
  else
    local_check_failed 1 "cannot inspect the source tree: $SC_TREE_REASON"
  fi
  tree_ok=0
else
  approval_state="$SC_TREE_STATE"
  approval_sha256=$(sc_sha256 "$SC_REPO_ROOT/$approval")
fi
if [ "$head_sha" != "$git_sha" ]; then
  local_check_failed 3 "REFUSED: --git-sha $git_sha is not HEAD ($head_sha)"
  tree_ok=0
fi
if [ "$tree_ok" -eq 1 ]; then
  sc_ok "HEAD=$head_sha, clean apart from the approval; approval=$approval approval-state=$approval_state approval-sha256=$approval_sha256"
fi

# --- prerequisite-swo1 ------------------------------------------------------------------------
sc_step prerequisite-swo1 "services aws backend and deployed configuration in this commit (SWO-1, Sv13-1)"
services_src="$SC_REPO_ROOT/modules/services/src/main"
config_src="$SC_REPO_ROOT/$DEPLOYED_CONFIG_SOURCE"
swo1_missing=""
if [ ! -d "$services_src" ]; then
  swo1_missing="$services_src not found; cannot confirm the aws backend"
elif grep -rqF "$SWO1_REFUSAL" "$services_src"; then
  where=$(grep -rlF "$SWO1_REFUSAL" "$services_src" | head -n 1)
  swo1_missing="the services aws backend refuses startup again ('$SWO1_REFUSAL' in ${where#"$SC_REPO_ROOT"/}); deploying would start local fakes or a crash loop"
elif [ ! -f "$config_src" ]; then
  swo1_missing="the deployed configuration $DEPLOYED_CONFIG_SOURCE does not exist (build-engineer stages it in the image)"
elif ! grep -Eq '^[[:space:]]*backend[[:space:]]*=[[:space:]]*"aws"' "$config_src"; then
  swo1_missing="$DEPLOYED_CONFIG_SOURCE does not set backend = \"aws\""
elif ! grep -Eq '^[[:space:]]*keys-env[[:space:]]*=[[:space:]]*"SCHOLARCHAIN_API_KEY_HASHES"' "$config_src"; then
  swo1_missing="$DEPLOYED_CONFIG_SOURCE does not set keys-env = \"SCHOLARCHAIN_API_KEY_HASHES\""
elif ! grep -Eq '^[[:space:]]*credentials[[:space:]]*=[[:space:]]*"container"' "$config_src"; then
  swo1_missing="$DEPLOYED_CONFIG_SOURCE does not set credentials = \"container\" (ECS task role, H13-13)"
fi
if [ -n "$swo1_missing" ]; then
  local_check_failed 4 "PREREQUISITE SWO-1 NOT MET: $swo1_missing. service-engineer (backend) or build-engineer (configuration staging) must repair it first."
else
  sc_ok "no '$SWO1_REFUSAL' refusal in modules/services/src/main; $DEPLOYED_CONFIG_SOURCE sets backend aws, keys-env and credentials container"
fi

# --- tools ------------------------------------------------------------------------------------
sc_step tools
if [ "$SC_DRY_RUN" -eq 1 ]; then
  # SWO-10 n-E: the dry run itself parses the placeholder task definition with jq (step
  # task-definitions), so jq is checked here; the other tools are only needed for a real run.
  sc_require_tools jq
  sc_skip "dry run (jq present; a real run also requires git sbt docker aws)"
else
  sc_require_tools git sbt docker aws jq
  sc_ok
fi

# --- aws-context ------------------------------------------------------------------------------
sc_step aws-context "read-only"
sc_capture caller_arn "arn:aws:sts::<account>:assumed-role/<role>/<session>" \
  aws sts get-caller-identity --region "$SC_REGION" --query Arn --output text
sc_info "caller $caller_arn"
sc_capture cluster_status "ACTIVE" \
  aws ecs describe-clusters --region "$SC_REGION" --clusters "$cluster" --query 'clusters[0].status' --output text
[ "$cluster_status" = "ACTIVE" ] || sc_fail 1 "ECS cluster $cluster is '$cluster_status', not ACTIVE (the human applies \`runtime\` first)"
sc_capture repo_uri "<account>.dkr.ecr.$SC_REGION.amazonaws.com/$repo_name" \
  aws ecr describe-repositories --region "$SC_REGION" --repository-names "$repo_name" \
  --query 'repositories[0].repositoryUri' --output text
registry="${repo_uri%%/*}"
target_image="$repo_uri:$git_sha"
service_names=()
for role in "${SC_ROLES[@]}"; do service_names+=("$(sc_service_name "$environment" "$role")"); done
declare -A current_td=() current_desired=()
sc_capture services_tsv "$(for s in "${service_names[@]}"; do printf '%s\tarn:aws:ecs:%s:<account>:task-definition/%s:1\t0\tACTIVE\n' "$s" "$SC_REGION" "$s"; done)" \
  aws ecs describe-services --region "$SC_REGION" --cluster "$cluster" --services "${service_names[@]}" \
  --query 'services[].[serviceName, taskDefinition, desiredCount, status]' --output text
while IFS=$'\t' read -r sname std sdesired sstatus; do
  [ -n "$sname" ] || continue
  role="${sname#"$SC_PROJECT-$environment-"}"
  [ "$sstatus" = "ACTIVE" ] || sc_fail 1 "service $sname is $sstatus, not ACTIVE"
  current_td[$role]="$std"
  current_desired[$role]="$sdesired"
done <<< "$services_tsv"
for role in "${SC_ROLES[@]}"; do
  [ -n "${current_td[$role]+x}" ] || sc_fail 1 "service $(sc_service_name "$environment" "$role") not found in cluster $cluster"
done
sc_ok "repository=$repo_uri target-image=$target_image"

# --- prerequisite-endpoints -------------------------------------------------------------------
sc_step prerequisite-endpoints "interface endpoints for running tasks"
if [ "$any_running" -eq 0 ]; then
  sc_skip "every desired count is 0"
else
  sc_capture endpoint_services "$(for e in "${REQUIRED_ENDPOINTS[@]}"; do printf 'com.amazonaws.%s.%s\t' "$SC_REGION" "$e"; done)" \
    aws ec2 describe-vpc-endpoints --region "$SC_REGION" \
    --filters Name=vpc-endpoint-type,Values=Interface "Name=tag:project,Values=$SC_PROJECT" Name=vpc-endpoint-state,Values=available \
    --query 'VpcEndpoints[].ServiceName' --output text
  endpoint_words=" $(printf '%s' "$endpoint_services" | tr '\t\n' '  ') "
  for e in "${REQUIRED_ENDPOINTS[@]}"; do
    case "$endpoint_words" in
      *" com.amazonaws.$SC_REGION.$e "*) sc_info "endpoint $e available" ;;
      *) sc_fail 4 "PREREQUISITE: interface endpoint com.amazonaws.$SC_REGION.$e is not available; the human enables network interface_endpoints_enabled through a reviewed apply first" ;;
    esac
  done
  sc_ok
fi

# --- task-definitions -------------------------------------------------------------------------
# R-P13 m1: this read-only gate (describe-task-definition only) runs before build and push, so a
# refused deployment has built nothing and pushed nothing to ECR. It needs only the aws-context
# values (repository URI, target image name, current task definitions), never the pushed image.
sc_step task-definitions "every service already runs a Terraform-registered revision with image $target_image (HD-16)"
declare -A new_td=()
for role in "${SC_ROLES[@]}"; do
  td="${current_td[$role]}"
  sc_capture td_json "{\"taskDefinition\":{\"family\":\"$(sc_service_name "$environment" "$role")\",\"containerDefinitions\":[{\"name\":\"$SC_CONTAINER_NAME\",\"image\":\"$target_image\",\"dockerLabels\":{\"$READY_LABEL\":\"true\",\"$SHA_LABEL\":\"$git_sha\"}}]}}" \
    aws ecs describe-task-definition --region "$SC_REGION" --task-definition "$td" --output json
  old_image=$(printf '%s' "$td_json" | jq -r --arg c "$SC_CONTAINER_NAME" '.taskDefinition.containerDefinitions[] | select(.name == $c) | .image')
  case "$old_image" in
    "$repo_uri":*) ;;
    *) sc_fail 1 "task definition $td runs image '$old_image', not from $repo_uri; refusing to rewrite it" ;;
  esac
  # SWO-1 readiness gate (I13-2): a role that will run tasks needs the human's reviewed
  # services_backend_ready = true for this image_tag, carried by the revision's docker labels.
  ready_label=$(printf '%s' "$td_json" | jq -r --arg c "$SC_CONTAINER_NAME" --arg k "$READY_LABEL" '.taskDefinition.containerDefinitions[] | select(.name == $c) | .dockerLabels[$k] // "absent"')
  sha_label=$(printf '%s' "$td_json" | jq -r --arg c "$SC_CONTAINER_NAME" --arg k "$SHA_LABEL" '.taskDefinition.containerDefinitions[] | select(.name == $c) | .dockerLabels[$k] // "absent"')
  if [ "${desired[$role]}" -gt 0 ]; then
    [ "$ready_label" = "true" ] \
      || sc_fail 4 "PREREQUISITE SWO-1: $role desired ${desired[$role]} but revision $td has $READY_LABEL=$ready_label; the human's reviewed runtime apply must set services_backend_ready = true for image_tag=$git_sha (graph run loaded and ACTIVE), or keep $role at 0"
    [ "$sha_label" = "$git_sha" ] \
      || sc_fail 4 "PREREQUISITE SWO-1: revision $td has $SHA_LABEL=$sha_label, not $git_sha; plan and apply runtime with image_tag=$git_sha first"
  fi
  sc_info "$role: $READY_LABEL=$ready_label $SHA_LABEL=$sha_label desired=${desired[$role]}"
  if [ "$old_image" = "$target_image" ]; then
    new_td[$role]="$td"
    sc_info "$role: current revision $td already runs $target_image (reused)"
    continue
  fi
  # HD-16 (H12-E3 item 4, H12-E5): task-definition registration is Terraform-managed. deploy.sh never
  # registers a revision; the human's reviewed `runtime` plan and apply with image_tag = the Git SHA
  # registers it and points the service at it.
  sc_fail 4 "PREREQUISITE: $role runs $td with image $old_image, not $target_image. Plan and apply the runtime root with image_tag=$git_sha (human, reviewed; HD-16), then rerun deploy.sh. deploy.sh does not register task definitions."
done
sc_ok

# --- build ------------------------------------------------------------------------------------
sc_step build "SCHOLARCHAIN_IMAGE_TAG=$git_sha sbt dockerLocal, then tag $target_image"
expected_local_ref="scholarchain-services:$git_sha"
if [ "$SC_DRY_RUN" -eq 1 ]; then
  sc_show 'DRY-RUN:' env "SCHOLARCHAIN_IMAGE_TAG=$git_sha" sbt -batch dockerLocal
  local_ref="$expected_local_ref"
  sc_show 'DRY-RUN:' git -C "$SC_REPO_ROOT" status --porcelain=v1 -z --untracked-files=all
  sc_show 'DRY-RUN:' docker tag "$local_ref" "$target_image"
  sc_skip "dry run"
else
  # B13-2: the local image tag is the Git SHA (SCHOLARCHAIN_IMAGE_TAG, 40-hex only).
  sc_run_tee "$SC_TMP/sbt-build.log" env "SCHOLARCHAIN_IMAGE_TAG=$git_sha" sbt -batch dockerLocal
  local_ref=$(grep -Eo -- '--tag scholarchain-services:[^ ]+' "$SC_TMP/sbt-build.log" | tail -n 1 | sed 's/^--tag //')
  [ -n "$local_ref" ] || sc_fail 1 "could not find the built image tag (scholarchain-services:<git sha>) in the sbt output"
  [ "$local_ref" = "$expected_local_ref" ] || sc_fail 1 "the build tagged $local_ref, expected $expected_local_ref"
  # R-P14-1 m2: the binding runs again here, and the approval's SHA-256 must still equal the value
  # recorded at source-tree (below), so the bound bytes are the recorded bytes.
  post_bind_rc=0
  sc_approval_binding "$approval" "$plan_sha" "$git_sha" || post_bind_rc=$?
  [ "$post_bind_rc" -eq 0 ] || sc_fail 3 "REFUSED: after the build: $SC_BINDING_REASON"
  # IN14-1: the same rule as source-tree, and the approval file is unchanged (state and SHA-256).
  post_rc=0
  sc_tree_check "$SC_REPO_ROOT" "$approval" || post_rc=$?
  if [ "$post_rc" -ne 0 ]; then
    for e in ${SC_TREE_ENTRIES[@]+"${SC_TREE_ENTRIES[@]:0:20}"}; do printf 'PORCELAIN %q\n' "$e" | sc_redact; done
    sc_fail 3 "REFUSED: the build changed the source tree; it must stay clean apart from the approval file: $SC_TREE_REASON"
  fi
  [ "$SC_TREE_STATE" = "$approval_state" ] && [ "$(sc_sha256 "$SC_REPO_ROOT/$approval")" = "$approval_sha256" ] \
    || sc_fail 3 "REFUSED: the approval $approval changed during the build (state or SHA-256); it must stay as approved"
  sc_run docker tag "$local_ref" "$target_image"
  sc_ok "local=$local_ref"
fi

# --- prerequisite-image -----------------------------------------------------------------------
sc_step prerequisite-image "deployed configuration in the image and architecture"
expected_arch="X86_64"
sc_capture expected_arch "X86_64" \
  aws ecs describe-task-definition --region "$SC_REGION" --task-definition "${current_td[query-api]}" \
  --query 'taskDefinition.runtimePlatform.cpuArchitecture' --output text
case "$expected_arch" in ARM64) docker_arch="arm64" ;; *) docker_arch="amd64" ;; esac
if [ "$SC_DRY_RUN" -eq 1 ]; then
  sc_show 'DRY-RUN:' docker create "$target_image"
  sc_show 'DRY-RUN:' docker cp "<container>:$SERVICES_CONFIG_PATH" -
  sc_show 'DRY-RUN:' docker rm "<container>"
  sc_show 'DRY-RUN:' docker image inspect --format '{{.Architecture}}' "$target_image"
  sc_skip "dry run"
else
  sc_capture cid "" docker create "$target_image"
  rc=0
  docker cp "$cid:$SERVICES_CONFIG_PATH" - > "$SC_TMP/config.tar" 2> "$SC_TMP/cp.err" || rc=$?
  sc_run docker rm "$cid"
  if [ "$rc" -ne 0 ]; then
    sc_redact < "$SC_TMP/cp.err"
    sc_fail 4 "PREREQUISITE SWO-1: the image has no $SERVICES_CONFIG_PATH (the deployed configuration; build-engineer packaging)"
  fi
  tar -xOf "$SC_TMP/config.tar" > "$SC_TMP/application.conf"
  grep -Eq '^[[:space:]]*backend[[:space:]]*=[[:space:]]*"aws"' "$SC_TMP/application.conf" \
    || sc_fail 4 "PREREQUISITE SWO-1: $SERVICES_CONFIG_PATH in the image does not set backend = \"aws\""
  grep -Eq '^[[:space:]]*keys-env[[:space:]]*=[[:space:]]*"SCHOLARCHAIN_API_KEY_HASHES"' "$SC_TMP/application.conf" \
    || sc_fail 4 "PREREQUISITE SWO-1: $SERVICES_CONFIG_PATH in the image does not set keys-env = \"SCHOLARCHAIN_API_KEY_HASHES\""
  grep -Eq '^[[:space:]]*credentials[[:space:]]*=[[:space:]]*"container"' "$SC_TMP/application.conf" \
    || sc_fail 4 "PREREQUISITE SWO-1: $SERVICES_CONFIG_PATH in the image does not set credentials = \"container\""
  sc_capture image_arch "" docker image inspect --format '{{.Architecture}}' "$target_image"
  [ "$image_arch" = "$docker_arch" ] || sc_fail 4 "image architecture $image_arch does not match the task definition ($expected_arch)"
  sc_ok "backend aws, keys-env set, credentials container, architecture $image_arch"
fi

# --- push -------------------------------------------------------------------------------------
sc_step push "$target_image (immutable tag)"
tag_exists=0
if sc_try_capture existing_digest "" aws ecr describe-images --region "$SC_REGION" --repository-name "$repo_name" \
  --image-ids "imageTag=$git_sha" --query 'imageDetails[0].imageDigest' --output text; then
  if [ "$SC_DRY_RUN" -eq 0 ] && [ -n "$existing_digest" ] && [ "$existing_digest" != "None" ]; then tag_exists=1; fi
elif ! printf '%s' "$SC_LAST_ERR" | grep -q 'ImageNotFoundException'; then
  printf '%s\n' "$SC_LAST_ERR"
  sc_fail 1 "ecr describe-images failed"
fi
if [ "$tag_exists" -eq 1 ]; then
  sc_info "tag $git_sha already in $repo_name (digest $existing_digest); immutable, not pushed again"
else
  if [ "$SC_DRY_RUN" -eq 1 ]; then
    echo "DRY-RUN: aws ecr get-login-password --region $SC_REGION | docker login --username AWS --password-stdin $registry" | sc_redact
  else
    sc_show 'RUN:' aws ecr get-login-password --region "$SC_REGION"
    sc_show 'RUN:' docker login --username AWS --password-stdin "$registry"
    rc=0
    aws ecr get-login-password --region "$SC_REGION" 2> "$SC_TMP/login.err" \
      | docker login --username AWS --password-stdin "$registry" > "$SC_TMP/login.out" 2>&1 || rc=$?
    sc_redact < "$SC_TMP/login.err"
    sc_redact < "$SC_TMP/login.out"
    [ "$rc" -eq 0 ] || sc_fail "$rc" "ECR login failed"
  fi
  sc_run docker push "$target_image"
fi
# The digest of the immutable tag, recorded and compared with every running task (verify).
sc_capture image_digest "sha256:<dry-run-digest>" aws ecr describe-images --region "$SC_REGION" --repository-name "$repo_name" \
  --image-ids "imageTag=$git_sha" --query 'imageDetails[0].imageDigest' --output text
if [ "$SC_DRY_RUN" -eq 0 ]; then
  printf '%s' "$image_digest" | grep -Eq '^sha256:[0-9a-f]{64}$' || sc_fail 1 "ECR returned no image digest for tag $git_sha (got '$image_digest')"
fi
echo "IMAGE-DIGEST $git_sha $image_digest"
scan_status="" deadline=$(($(date +%s) + scan_s))
while :; do
  sc_try_capture scan_status "COMPLETE" aws ecr describe-image-scan-findings --region "$SC_REGION" --repository-name "$repo_name" \
    --image-id "imageTag=$git_sha" --query 'imageScanStatus.status' --output text || true
  case "$scan_status" in
    COMPLETE) break ;;
    FAILED | UNSUPPORTED_IMAGE)
      # R-P12-1 n3: an unscanned image is never deployed without a recorded approval.
      if [ -z "$allow_unscanned" ]; then
        sc_fail 3 "REFUSED: image scan status $scan_status (the image was not scanned); rerun with --allow-unscanned-image <recorded approval under docs/agent-runs/> only after the human approves deploying an unscanned image"
      fi
      sc_warn "image scan status $scan_status; deploying unscanned under the recorded approval $allow_unscanned"
      break
      ;;
  esac
  [ "$(date +%s)" -lt "$deadline" ] || sc_fail 6 "image scan did not complete within $scan_s s (last status '${scan_status:-unknown}')"
  sleep 10
done
if [ "$scan_status" = "COMPLETE" ]; then
  sc_capture severities "{}" aws ecr describe-image-scan-findings --region "$SC_REGION" --repository-name "$repo_name" \
    --image-id "imageTag=$git_sha" --query 'imageScanFindings.findingSeverityCounts' --output json
else
  severities="{}"
  echo "SCAN-UNSCANNED $git_sha status=$scan_status approval=$allow_unscanned"
fi
echo "SCAN-FINDINGS $git_sha $(printf '%s' "$severities" | tr -d ' \n')"
if [ "$SC_DRY_RUN" -eq 0 ]; then
  critical=$(printf '%s' "$severities" | jq -r '.CRITICAL // 0')
  if [ "$critical" != "0" ] && [ "$allow_critical" -eq 0 ]; then
    sc_fail 3 "REFUSED: $critical CRITICAL scan finding(s); review them, or rerun with --allow-critical-findings under a recorded approval"
  fi
fi
sc_ok

# --- update-services --------------------------------------------------------------------------
sc_step update-services "changes follow, one line per role, before any update"
for role in "${SC_ROLES[@]}"; do
  echo "CHANGE $role task-definition ${current_td[$role]} -> ${new_td[$role]} desired ${current_desired[$role]} -> ${desired[$role]}" | sc_redact
done
for role in "${SC_ROLES[@]}"; do
  sc_capture _ignored "" aws ecs update-service --region "$SC_REGION" --cluster "$cluster" \
    --service "$(sc_service_name "$environment" "$role")" --task-definition "${new_td[$role]}" \
    --desired-count "${desired[$role]}" --query 'service.serviceName' --output text
done
sc_ok

# --- wait-stable ------------------------------------------------------------------------------
sc_step wait-stable "bound $stability_s s"
if [ "$SC_DRY_RUN" -eq 1 ]; then
  sc_show 'DRY-RUN:' aws ecs describe-services --region "$SC_REGION" --cluster "$cluster" --services "${service_names[@]}" \
    --query 'services[].[serviceName, desiredCount, runningCount, length(deployments), deployments[?status==`PRIMARY`] | [0].rolloutState, deployments[?status==`PRIMARY`] | [0].taskDefinition]' --output text
  sc_skip "dry run"
else
  deadline=$(($(date +%s) + stability_s))
  while :; do
    out=$(aws ecs describe-services --region "$SC_REGION" --cluster "$cluster" --services "${service_names[@]}" \
      --query 'services[].[serviceName, desiredCount, runningCount, length(deployments), deployments[?status==`PRIMARY`] | [0].rolloutState, deployments[?status==`PRIMARY`] | [0].taskDefinition]' \
      --output text 2> "$SC_TMP/wait.err") || { sc_redact < "$SC_TMP/wait.err"; sc_fail 1 "describe-services failed while waiting"; }
    stable=1
    while IFS=$'\t' read -r sname sdes srun sdeps sroll std; do
      [ -n "$sname" ] || continue
      role="${sname#"$SC_PROJECT-$environment-"}"
      printf 'WAIT %s desired=%s running=%s deployments=%s rollout=%s\n' "$sname" "$sdes" "$srun" "$sdeps" "$sroll"
      if [ "$sroll" = "FAILED" ]; then sc_fail 1 "rollout of $sname FAILED (circuit breaker; ECS rolls back to the previous revision). See the service events and log group."; fi
      if [ "$std" != "${new_td[$role]}" ] || [ "$sdes" != "$srun" ] || [ "$sdeps" != "1" ] || [ "$sroll" != "COMPLETED" ]; then stable=0; fi
    done <<< "$out"
    if [ "$stable" -eq 1 ]; then break; fi
    [ "$(date +%s)" -lt "$deadline" ] || sc_fail 6 "services not stable within $stability_s s (state above); the human decides: wait, rollback.sh, or desired 0"
    sleep 15
  done
  sc_ok
fi

# --- verify -----------------------------------------------------------------------------------
sc_step verify "deployed revision = $git_sha"
declare -A verified_td=() verified_tasks=()
for role in "${SC_ROLES[@]}"; do
  sname=$(sc_service_name "$environment" "$role")
  sc_capture live_td "${new_td[$role]}" aws ecs describe-services --region "$SC_REGION" --cluster "$cluster" \
    --services "$sname" --query 'services[0].taskDefinition' --output text
  [ "$live_td" = "${new_td[$role]}" ] || sc_fail 1 "$sname runs $live_td, expected ${new_td[$role]}"
  sc_capture live_image "$target_image" aws ecs describe-task-definition --region "$SC_REGION" --task-definition "$live_td" \
    --query "taskDefinition.containerDefinitions[?name=='$SC_CONTAINER_NAME'] | [0].image" --output text
  [ "${live_image##*:}" = "$git_sha" ] || sc_fail 1 "$sname task definition image tag ${live_image##*:} is not $git_sha"
  sc_capture task_arns "" aws ecs list-tasks --region "$SC_REGION" --cluster "$cluster" --service-name "$sname" \
    --desired-status RUNNING --query 'taskArns' --output text
  n_tasks=0
  if [ -n "$task_arns" ] && [ "$task_arns" != "None" ]; then
    # shellcheck disable=SC2086 # word splitting of the task ARN list is intended
    sc_capture task_rows "" aws ecs describe-tasks --region "$SC_REGION" --cluster "$cluster" --tasks $task_arns \
      --query "tasks[].[taskDefinitionArn, containers[?name=='$SC_CONTAINER_NAME'] | [0].image, containers[?name=='$SC_CONTAINER_NAME'] | [0].imageDigest]" --output text
    while IFS=$'\t' read -r ttd timg tdig; do
      [ -n "$ttd" ] || continue
      n_tasks=$((n_tasks + 1))
      [ "$ttd" = "$live_td" ] && [ "${timg##*:}" = "$git_sha" ] || sc_fail 1 "$sname has a running task on $ttd / $timg"
      # I13-2: the running image digest must be the pushed digest of the Git SHA tag.
      [ "$tdig" = "$image_digest" ] || sc_fail 1 "$sname has a running task with image digest '$tdig', expected $image_digest"
    done <<< "$task_rows"
  fi
  if [ "$SC_DRY_RUN" -eq 0 ] && [ "$n_tasks" -ne "${desired[$role]}" ]; then
    sc_fail 1 "$sname runs $n_tasks task(s), desired ${desired[$role]}"
  fi
  verified_td[$role]="$live_td"
  verified_tasks[$role]="$n_tasks"
  echo "VERIFIED $role task-definition=$live_td image-tag=${live_image##*:} image-digest=$image_digest running-tasks=$n_tasks" | sc_redact
done
sc_ok

# --- record -----------------------------------------------------------------------------------
sc_step record
{
  echo "deployment environment=$environment region=$SC_REGION git-sha=$git_sha approval=$approval at=$(sc_now)"
  echo "runtime-plan-sha256=$plan_sha"
  # IN14-1: the approval is committed later with the phase evidence; its SHA-256 must equal this.
  echo "approval-sha256=$approval_sha256 approval-state=$approval_state"
  echo "caller=$caller_arn"
  echo "image=$target_image image-digest=$image_digest"
  echo "image-scan status=${scan_status:-unknown}${allow_unscanned:+ unscanned-approval=$allow_unscanned}"
  for role in "${SC_ROLES[@]}"; do
    # The revision is the task-definition ARN ending in :<revision>, as verified on the service.
    echo "DEPLOYED $role task-definition=${verified_td[$role]:-${new_td[$role]}} image=$target_image image-digest=$image_digest desired=${desired[$role]} running=${verified_tasks[$role]:-unknown}"
  done
} | sc_redact > "$SC_TMP/record.txt"
cat "$SC_TMP/record.txt"
if [ -n "$record_file" ]; then
  if [ "$SC_DRY_RUN" -eq 1 ]; then
    sc_info "would write the record to $record_file"
  else
    cp "$SC_TMP/record.txt" "$record_file"
    sc_info "record written to $record_file"
  fi
fi
sc_ok
if [ "$first_local_failure" -ne 0 ]; then
  printf 'RESULT %s FAIL exit=%s dry-run: a local check failed (FAIL lines above)\n' "$SC_SCRIPT" "$first_local_failure"
  exit "$first_local_failure"
fi
if [ "$SC_DRY_RUN" -eq 1 ]; then sc_result_ok "dry-run git-sha=$git_sha (nothing was changed)"; else sc_result_ok "git-sha=$git_sha"; fi
