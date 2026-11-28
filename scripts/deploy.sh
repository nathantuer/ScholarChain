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
#     --approval-ref <recorded approval> \
#     [--stability-timeout-seconds 900] [--scan-timeout-seconds 300] [--allow-critical-findings] \
#     [--allow-unscanned-image <recorded approval>] [--record-file <file>] [--dry-run]
#
# --desired-counts names all six roles explicitly, each 0..2 (P8: more needs human thresholds).
# --approval-ref and --allow-unscanned-image name existing files under docs/agent-runs/
# (scripts/lib/common.sh).
#
# Steps (markers `STEP <name> BEGIN|OK|SKIP|FAIL`), each printed before it changes anything:
#   arguments           validates the arguments.
#   source-tree         refuses (exit 3) a dirty tree (`git status --porcelain` not empty) and a
#                       --git-sha that is not HEAD.
#   prerequisite-swo1   refuses (exit 4) while the services `aws` backend is not implemented:
#                       modules/services still contains the Phase 10 refusal "backend aws is not
#                       wired" (SWO-1, docs/agent-runs/phase-12/subsequent-work-orders.md). Local
#                       fakes are never deployed.
#   tools               git, sbt, docker, aws, jq on PATH.
#   aws-context         read-only: caller (redacted), the ECS cluster, the six services with their
#                       current task definition and desired count, the ECR repository URI.
#   prerequisite-endpoints  when any desired count is above 0: the VPC interface endpoints
#                       ecr.api, ecr.dkr, logs and secretsmanager exist and are available (the
#                       tasks have no other path to them, README section 13.3).
#   build               `sbt -batch dockerLocal` (local image scholarchain-services:<version>),
#                       then the tree must still be clean; tag <repository>:<git sha>. No `latest`.
#   prerequisite-image  the image contains the deployed configuration at
#                       /app/config/application.conf with backend = "aws" and
#                       keys-env = "SCHOLARCHAIN_API_KEY_HASHES" (read with docker create/cp; the
#                       file is never printed); the image architecture matches the task definition.
#   push                ECR login (password through standard input, never printed); push the Git
#                       SHA tag unless that immutable tag already exists; wait for the scan on push
#                       (bounded) and print the severity counts; CRITICAL findings fail unless
#                       --allow-critical-findings. A scan status FAILED or UNSUPPORTED_IMAGE (the
#                       image was not scanned) is refused (exit 3) unless
#                       --allow-unscanned-image <recorded approval> is given (review R-P12-1 n3);
#                       then the approval is printed and recorded with the deployment.
#   task-definitions    per role: the current revision must already run <repository>:<git sha>,
#                       registered by the human's reviewed `runtime` apply with image_tag = the
#                       sha (HD-16, decided H12-E3: registration is Terraform-managed). Otherwise
#                       the step refuses with exit 4 and names that apply. deploy.sh never
#                       registers a task definition. Sequence (Phase 13): build and push the image
#                       by SHA; human-reviewed `runtime` plan and apply with that image_tag; then
#                       deploy.sh sets the desired counts and verifies.
#   update-services     prints old and new task definition and desired count per role, then
#                       ecs update-service per role.
#   wait-stable         polls describe-services until every service has one deployment, rollout
#                       COMPLETED and running = desired; FAILED rollout (circuit breaker) fails;
#                       bounded by --stability-timeout-seconds (default 900, max 1800; exit 6).
#   verify              every service's task definition image tag equals the Git SHA, and every
#                       running task runs that task definition and image.
#   record              DEPLOYED lines (also written to --record-file when given).
#
# --dry-run runs only the local checks (arguments, source tree, SWO-1 source check) and prints
# every other command without running it (no AWS, no docker, no sbt). A dry run assumes that the
# Terraform-registered revision already runs the target image <repository>:<git sha> (HD-16), so it
# takes the reuse branch of task-definitions and still prints the update-services, wait-stable,
# verify and record commands. It exits with the status of the first failing local check (still
# printing the commands), else 0.
#
# Exit status: 0 deployed and verified; 1 a command or verification failed; 2 usage error;
# 3 refused (dirty tree, sha not HEAD, critical findings, unscanned image); 4 prerequisite not met (SWO-1, image
# configuration, endpoints, tool, task definition: the current revision does not run
# <repository>:<git sha>; apply `runtime` with image_tag first, HD-16); 6 the stability or scan
# bound was reached.
#
# end of help

set -Eeuo pipefail
# shellcheck source=lib/common.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)/lib/common.sh"

readonly SERVICES_CONFIG_PATH="/app/config/application.conf"
readonly SWO1_REFUSAL="backend aws is not wired"
readonly REQUIRED_ENDPOINTS=(ecr.api ecr.dkr logs secretsmanager)

environment="" git_sha="" desired_arg="" approval="" record_file=""
stability_s=900 scan_s=300 allow_critical=0 allow_unscanned=""
while [ "$#" -gt 0 ]; do
  case "$1" in
    --environment) sc_need_value "$@"; environment="$2"; shift 2 ;;
    --git-sha) sc_need_value "$@"; git_sha="$2"; shift 2 ;;
    --desired-counts) sc_need_value "$@"; desired_arg="$2"; shift 2 ;;
    --approval-ref) sc_need_value "$@"; approval="$2"; shift 2 ;;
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
sc_check_environment "$environment"
sc_check_approval "$approval"
if [ -n "$allow_unscanned" ]; then sc_check_approval "$allow_unscanned" --allow-unscanned-image; fi
printf '%s' "$git_sha" | grep -Eq "$SC_SHA40_RE" || sc_usage_error "--git-sha must be the full 40-hex lowercase commit SHA"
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
sc_ok "environment=$environment cluster=$cluster repository=$repo_name git-sha=$git_sha approval=$approval"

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
sc_step source-tree "clean tree and --git-sha = HEAD"
sc_require_tools git
porcelain=$(git -C "$SC_REPO_ROOT" status --porcelain)
head_sha=$(git -C "$SC_REPO_ROOT" rev-parse HEAD)
tree_ok=1
if [ -n "$porcelain" ]; then
  printf '%s\n' "$porcelain" | head -n 20 | sc_redact
  local_check_failed 3 "REFUSED: the source tree is dirty ($(printf '%s\n' "$porcelain" | wc -l | tr -d ' ') entries above); deploy only a committed revision"
  tree_ok=0
fi
if [ "$head_sha" != "$git_sha" ]; then
  local_check_failed 3 "REFUSED: --git-sha $git_sha is not HEAD ($head_sha)"
  tree_ok=0
fi
if [ "$tree_ok" -eq 1 ]; then sc_ok "HEAD=$head_sha, clean"; fi

# --- prerequisite-swo1 ------------------------------------------------------------------------
sc_step prerequisite-swo1 "services aws backend implemented (SWO-1)"
services_src="$SC_REPO_ROOT/modules/services/src/main"
if [ ! -d "$services_src" ]; then
  local_check_failed 4 "PREREQUISITE SWO-1: $services_src not found; cannot confirm the aws backend"
elif grep -rqF "$SWO1_REFUSAL" "$services_src"; then
  where=$(grep -rlF "$SWO1_REFUSAL" "$services_src" | head -n 1)
  local_check_failed 4 "PREREQUISITE SWO-1 NOT MET: the services aws backend still refuses startup ('$SWO1_REFUSAL' in ${where#"$SC_REPO_ROOT"/}). Deploying would start local fakes or a crash loop; SWO-1 (service-engineer) must land first."
else
  sc_ok "no '$SWO1_REFUSAL' refusal in modules/services/src/main"
fi

# --- tools ------------------------------------------------------------------------------------
sc_step tools
if [ "$SC_DRY_RUN" -eq 1 ]; then
  sc_skip "dry run (would require git sbt docker aws jq)"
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

# --- build ------------------------------------------------------------------------------------
sc_step build "sbt dockerLocal, then tag $target_image"
if [ "$SC_DRY_RUN" -eq 1 ]; then
  sc_show 'DRY-RUN:' sbt -batch dockerLocal
  local_ref="scholarchain-services:<version>"
  sc_show 'DRY-RUN:' git -C "$SC_REPO_ROOT" status --porcelain
  sc_show 'DRY-RUN:' docker tag "$local_ref" "$target_image"
  sc_skip "dry run"
else
  sc_run_tee "$SC_TMP/sbt-build.log" sbt -batch dockerLocal
  local_ref=$(grep -Eo -- '--tag scholarchain-services:[^ ]+' "$SC_TMP/sbt-build.log" | tail -n 1 | sed 's/^--tag //')
  [ -n "$local_ref" ] || sc_fail 1 "could not find the built image tag (scholarchain-services:<version>) in the sbt output"
  [ -z "$(git -C "$SC_REPO_ROOT" status --porcelain)" ] || sc_fail 3 "REFUSED: the build changed the source tree; it must stay clean"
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
  sc_capture image_arch "" docker image inspect --format '{{.Architecture}}' "$target_image"
  [ "$image_arch" = "$docker_arch" ] || sc_fail 4 "image architecture $image_arch does not match the task definition ($expected_arch)"
  sc_ok "backend aws, keys-env set, architecture $image_arch"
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

# --- task-definitions -------------------------------------------------------------------------
sc_step task-definitions "every service already runs a Terraform-registered revision with image $target_image (HD-16)"
declare -A new_td=()
for role in "${SC_ROLES[@]}"; do
  td="${current_td[$role]}"
  sc_capture td_json "{\"taskDefinition\":{\"family\":\"$(sc_service_name "$environment" "$role")\",\"containerDefinitions\":[{\"name\":\"$SC_CONTAINER_NAME\",\"image\":\"$target_image\"}]}}" \
    aws ecs describe-task-definition --region "$SC_REGION" --task-definition "$td" --output json
  old_image=$(printf '%s' "$td_json" | jq -r --arg c "$SC_CONTAINER_NAME" '.taskDefinition.containerDefinitions[] | select(.name == $c) | .image')
  case "$old_image" in
    "$repo_uri":*) ;;
    *) sc_fail 1 "task definition $td runs image '$old_image', not from $repo_uri; refusing to rewrite it" ;;
  esac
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
      --query "tasks[].[taskDefinitionArn, containers[?name=='$SC_CONTAINER_NAME'] | [0].image]" --output text
    while IFS=$'\t' read -r ttd timg; do
      [ -n "$ttd" ] || continue
      n_tasks=$((n_tasks + 1))
      [ "$ttd" = "$live_td" ] && [ "${timg##*:}" = "$git_sha" ] || sc_fail 1 "$sname has a running task on $ttd / $timg"
    done <<< "$task_rows"
  fi
  if [ "$SC_DRY_RUN" -eq 0 ] && [ "$n_tasks" -ne "${desired[$role]}" ]; then
    sc_fail 1 "$sname runs $n_tasks task(s), desired ${desired[$role]}"
  fi
  echo "VERIFIED $role task-definition=$live_td image-tag=${live_image##*:} running-tasks=$n_tasks" | sc_redact
done
sc_ok

# --- record -----------------------------------------------------------------------------------
sc_step record
{
  echo "deployment environment=$environment git-sha=$git_sha approval=$approval at=$(sc_now)"
  echo "caller=$caller_arn"
  echo "image-scan status=${scan_status:-unknown}${allow_unscanned:+ unscanned-approval=$allow_unscanned}"
  for role in "${SC_ROLES[@]}"; do
    echo "DEPLOYED $role task-definition=${new_td[$role]} image=$target_image desired=${desired[$role]}"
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
