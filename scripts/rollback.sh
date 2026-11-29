#!/usr/bin/env bash
# rollback.sh: roll ECS services back to a named previous task-definition revision or Git SHA
# image tag (ScholarChain, Phase 12, work order I12-3).
#
# Executed by deploy-engineer (deployment) or incident-responder (incident) after a recorded
# approval, or by the human (docs/agents.md sections 3.3 and 4, P13; the guard blocks every other
# identity). It never runs Terraform, never registers or deregisters a task definition, never
# deletes an image or any data, and never changes a desired count (capacity stays as it is).
#
# Usage (one target form):
#   scripts/rollback.sh --environment course --approval-ref <ref> --to-git-sha <40-hex sha> \
#     [--roles query-api,jobs-api,...] [--max-lookback 30] [--stability-timeout-seconds 900] \
#     [--record-file <file>] [--dry-run]
#   scripts/rollback.sh --environment course --approval-ref <ref> \
#     --to-revision query-api=7 [--to-revision jobs-api=5 ...] [same options]
#
# --to-git-sha: the tag must exist in the one ECR repository. For each selected role (default all
#   six) the script walks back from the service's current revision (at most --max-lookback
#   revisions, default 30, max 100) and takes the newest ACTIVE revision of the role's family whose
#   `service` container image is <repository>:<sha>. A role already on that image is left as is.
#   Earlier revisions stay ACTIVE because `runtime` sets skip_destroy = true on its task
#   definitions (H13-8, SWO-9): an apply with a new image_tag registers revision N+1 and leaves N
#   registered. Revisions registered before that setting was applied, or deregistered later by
#   the human (README section 14.10), are INACTIVE and never chosen.
#   No such revision: exit 4. If the revision is older than --max-lookback, raise it (at most
#   100); if it is INACTIVE or was never registered, a new revision comes only from the human's
#   reviewed `runtime` plan and apply with image_tag = the sha (HD-16; neither a rollback nor
#   deploy.sh registers one). The image must also still be in ECR (lifecycle: newest 20 kept).
# --to-revision ROLE=N: that exact revision of the role's family (scholarchain-<env>-<role>:N); it
#   must be ACTIVE and its image must be a Git SHA tag of the repository that still exists in ECR.
#   Only the named roles change.
#
# Steps (markers `STEP <name> BEGIN|OK|SKIP|FAIL`): arguments, tools, aws-context (read-only:
# caller, cluster, the services' current task definitions), resolve-targets (read-only:
# describe-task-definition, ecr describe-images), update-services (prints every CHANGE line, then
# ecs update-service --task-definition per changed role), wait-stable (bounded,
# --stability-timeout-seconds, default 900, max 1800), verify (task definition and running task
# images equal the target), record (ROLLED-BACK lines, also --record-file).
#
# --dry-run prints every command and runs none (no AWS).
#
# Exit status: 0 rolled back and verified (or already on the target); 1 a command or verification
# failed; 2 usage error; 4 the target revision or image does not exist or is not ACTIVE, or a tool
# is missing; 6 the stability bound was reached.
#
# end of help

set -Eeuo pipefail
# shellcheck source=lib/common.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)/lib/common.sh"

environment="" approval="" to_sha="" roles_arg="" record_file=""
max_lookback=30 stability_s=900
revision_args=()
while [ "$#" -gt 0 ]; do
  case "$1" in
    --environment) sc_need_value "$@"; environment="$2"; shift 2 ;;
    --approval-ref) sc_need_value "$@"; approval="$2"; shift 2 ;;
    --to-git-sha) sc_need_value "$@"; to_sha="$2"; shift 2 ;;
    --to-revision) sc_need_value "$@"; revision_args+=("$2"); shift 2 ;;
    --roles) sc_need_value "$@"; roles_arg="$2"; shift 2 ;;
    --max-lookback) sc_need_value "$@"; max_lookback="$2"; shift 2 ;;
    --stability-timeout-seconds) sc_need_value "$@"; stability_s="$2"; shift 2 ;;
    --record-file) sc_need_value "$@"; record_file="$2"; shift 2 ;;
    --dry-run) SC_DRY_RUN=1; shift ;;
    -h | --help) sc_usage; exit 0 ;;
    *) sc_usage_error "unknown argument: $1" ;;
  esac
done

# --- arguments --------------------------------------------------------------------------------
sc_step arguments
[ -n "$environment" ] || sc_usage_error "missing --environment"
[ -n "$approval" ] || sc_usage_error "missing --approval-ref"
sc_check_environment "$environment"
sc_check_approval "$approval"
if [ -n "$to_sha" ] && [ "${#revision_args[@]}" -gt 0 ]; then sc_usage_error "give --to-git-sha or --to-revision, not both"; fi
if [ -z "$to_sha" ] && [ "${#revision_args[@]}" -eq 0 ]; then sc_usage_error "missing target: --to-git-sha or --to-revision ROLE=N"; fi
sc_is_int "$max_lookback" && [ "$max_lookback" -ge 1 ] && [ "$max_lookback" -le 100 ] || sc_usage_error "--max-lookback must be 1..100"
sc_is_int "$stability_s" && [ "$stability_s" -ge 60 ] && [ "$stability_s" -le 1800 ] || sc_usage_error "--stability-timeout-seconds must be 60..1800"
declare -A target_rev=()
roles=()
if [ -n "$to_sha" ]; then
  printf '%s' "$to_sha" | grep -Eq "$SC_SHA40_RE" || sc_usage_error "--to-git-sha must be a full 40-hex lowercase Git SHA"
  if [ -n "$roles_arg" ]; then
    IFS=',' read -r -a roles <<< "$roles_arg"
  else
    roles=("${SC_ROLES[@]}")
  fi
else
  [ -z "$roles_arg" ] || sc_usage_error "--roles applies to --to-git-sha only; --to-revision names its roles"
  for p in "${revision_args[@]}"; do
    role="${p%%=*}" n="${p#*=}"
    [ "$role" != "$p" ] || sc_usage_error "--to-revision '$p' is not ROLE=N"
    sc_is_int "$n" && [ "$n" -ge 1 ] || sc_usage_error "--to-revision $role: '$n' is not a revision number"
    [ -z "${target_rev[$role]+x}" ] || sc_usage_error "--to-revision names $role twice"
    target_rev[$role]="$n"
    roles+=("$role")
  done
fi
for role in "${roles[@]}"; do sc_is_role "$role" || sc_usage_error "unknown role '$role'"; done
cluster=$(sc_cluster_name "$environment")
repo_name=$(sc_repo_name "$environment")
sc_ok "environment=$environment roles=${roles[*]} target=${to_sha:-revisions} approval=$approval"

# --- tools ------------------------------------------------------------------------------------
sc_step tools
if [ "$SC_DRY_RUN" -eq 1 ]; then sc_skip "dry run (would require aws)"; else sc_require_tools aws; sc_ok; fi

# --- aws-context ------------------------------------------------------------------------------
sc_step aws-context "read-only"
sc_capture caller_arn "arn:aws:sts::<account>:assumed-role/<role>/<session>" \
  aws sts get-caller-identity --region "$SC_REGION" --query Arn --output text
sc_info "caller $caller_arn"
sc_capture repo_uri "<account>.dkr.ecr.$SC_REGION.amazonaws.com/$repo_name" \
  aws ecr describe-repositories --region "$SC_REGION" --repository-names "$repo_name" \
  --query 'repositories[0].repositoryUri' --output text
declare -A current_td=()
for role in "${roles[@]}"; do
  sname=$(sc_service_name "$environment" "$role")
  sc_capture td "arn:aws:ecs:$SC_REGION:<account>:task-definition/$sname:12" \
    aws ecs describe-services --region "$SC_REGION" --cluster "$cluster" --services "$sname" \
    --query 'services[0].taskDefinition' --output text
  [ -n "$td" ] && [ "$td" != "None" ] || sc_fail 1 "service $sname not found in cluster $cluster"
  current_td[$role]="$td"
  sc_info "$role currently on $td"
done
sc_ok

# image_exists <tag>: 0 when the tag is in the repository.
image_exists() {
  local digest
  if sc_try_capture digest "sha256:<digest>" aws ecr describe-images --region "$SC_REGION" --repository-name "$repo_name" \
    --image-ids "imageTag=$1" --query 'imageDetails[0].imageDigest' --output text; then
    [ -n "$digest" ] && [ "$digest" != "None" ]
  else
    printf '%s' "$SC_LAST_ERR" | grep -q 'ImageNotFoundException' && return 1
    printf '%s\n' "$SC_LAST_ERR"
    sc_fail 1 "ecr describe-images failed"
  fi
}

# --- resolve-targets --------------------------------------------------------------------------
sc_step resolve-targets "read-only"
declare -A new_td=()
if [ -n "$to_sha" ]; then
  image_exists "$to_sha" || sc_fail 4 "image tag $to_sha does not exist in $repo_name; nothing to roll back to"
  target_image="$repo_uri:$to_sha"
  for role in "${roles[@]}"; do
    td="${current_td[$role]}"
    family_rev="${td##*/}"
    family="${family_rev%:*}" cur="${family_rev##*:}"
    sc_capture cur_image "$repo_uri:<current sha>" aws ecs describe-task-definition --region "$SC_REGION" --task-definition "$td" \
      --query "taskDefinition.containerDefinitions[?name=='$SC_CONTAINER_NAME'] | [0].image" --output text
    if [ "$cur_image" = "$target_image" ]; then
      new_td[$role]="$td"
      sc_info "$role already on $target_image ($td); unchanged"
      continue
    fi
    if [ "$SC_DRY_RUN" -eq 1 ]; then
      sc_show 'DRY-RUN:' aws ecs describe-task-definition --region "$SC_REGION" --task-definition "$family:<current-1 .. current-$max_lookback>" \
        --query "[taskDefinition.status, taskDefinition.containerDefinitions[?name=='$SC_CONTAINER_NAME'] | [0].image]" --output text
      new_td[$role]="arn:aws:ecs:$SC_REGION:<account>:task-definition/$family:<found>"
      continue
    fi
    sc_is_int "$cur" || sc_fail 1 "cannot read the revision number of $td"
    found="" lowest=$((cur - max_lookback))
    if [ "$lowest" -lt 1 ]; then lowest=1; fi
    rev=$((cur - 1))
    while [ "$rev" -ge "$lowest" ]; do
      if sc_try_capture row "" aws ecs describe-task-definition --region "$SC_REGION" --task-definition "$family:$rev" \
        --query "[taskDefinition.taskDefinitionArn, taskDefinition.status, taskDefinition.containerDefinitions[?name=='$SC_CONTAINER_NAME'] | [0].image]" --output text; then
        IFS=$'\t' read -r rarn rstatus rimage <<< "$row"
        if [ "$rimage" = "$target_image" ] && [ "$rstatus" = "ACTIVE" ]; then found="$rarn"; break; fi
      fi
      rev=$((rev - 1))
    done
    if [ -z "$found" ]; then
      if [ "$lowest" -gt 1 ]; then
        lookback_hint="revisions below $lowest were not searched: raise --max-lookback (now $max_lookback, at most 100)"
      else
        lookback_hint="every earlier revision was searched"
      fi
      sc_fail 4 "$role: no ACTIVE revision of $family between $lowest and $((cur - 1)) runs $target_image ($lookback_hint). A revision deregistered by the human, or registered before skip_destroy = true was applied, is INACTIVE and cannot be used; a new revision comes only from a reviewed runtime plan and apply with image_tag=$to_sha (HD-16)."
    fi
    new_td[$role]="$found"
    sc_info "$role -> $found"
  done
else
  for role in "${roles[@]}"; do
    family=$(sc_service_name "$environment" "$role")
    placeholder="arn:aws:ecs:$SC_REGION:<account>:task-definition/$family:${target_rev[$role]}"$'\t'"ACTIVE"$'\t'"$repo_uri:0000000000000000000000000000000000000000"
    sc_capture row "$placeholder" \
      aws ecs describe-task-definition --region "$SC_REGION" --task-definition "$family:${target_rev[$role]}" \
      --query "[taskDefinition.taskDefinitionArn, taskDefinition.status, taskDefinition.containerDefinitions[?name=='$SC_CONTAINER_NAME'] | [0].image]" --output text
    IFS=$'\t' read -r rarn rstatus rimage <<< "$row"
    [ "$rstatus" = "ACTIVE" ] || sc_fail 4 "$family:${target_rev[$role]} is $rstatus, not ACTIVE"
    case "$rimage" in "$repo_uri":*) ;; *) sc_fail 4 "$family:${target_rev[$role]} runs '$rimage', not an image of $repo_uri" ;; esac
    tag="${rimage##*:}"
    printf '%s' "$tag" | grep -Eq "$SC_SHA40_RE" || sc_fail 4 "$family:${target_rev[$role]} image tag '$tag' is not a Git SHA"
    image_exists "$tag" || sc_fail 4 "$family:${target_rev[$role]} image tag $tag no longer exists in $repo_name"
    new_td[$role]="$rarn"
    sc_info "$role -> $rarn (image tag $tag)"
  done
fi
sc_ok

# --- update-services --------------------------------------------------------------------------
sc_step update-services "changes follow before any update; desired counts are not changed"
changed=()
for role in "${roles[@]}"; do
  if [ "${new_td[$role]}" = "${current_td[$role]}" ]; then
    echo "UNCHANGED $role ${current_td[$role]}" | sc_redact
  else
    echo "CHANGE $role task-definition ${current_td[$role]} -> ${new_td[$role]}" | sc_redact
    changed+=("$role")
  fi
done
for role in "${changed[@]+"${changed[@]}"}"; do
  sc_capture _ignored "" aws ecs update-service --region "$SC_REGION" --cluster "$cluster" \
    --service "$(sc_service_name "$environment" "$role")" --task-definition "${new_td[$role]}" \
    --query 'service.serviceName' --output text
done
sc_ok "${#changed[@]} service(s) updated"

# --- wait-stable ------------------------------------------------------------------------------
sc_step wait-stable "bound $stability_s s"
if [ "${#changed[@]}" -eq 0 ]; then
  sc_skip "nothing changed"
elif [ "$SC_DRY_RUN" -eq 1 ]; then
  sc_show 'DRY-RUN:' aws ecs describe-services --region "$SC_REGION" --cluster "$cluster" --services "<changed services>" \
    --query 'services[].[serviceName, desiredCount, runningCount, length(deployments), deployments[?status==`PRIMARY`] | [0].rolloutState]' --output text
  sc_skip "dry run"
else
  names=()
  for role in "${changed[@]}"; do names+=("$(sc_service_name "$environment" "$role")"); done
  deadline=$(($(date +%s) + stability_s))
  while :; do
    out=$(aws ecs describe-services --region "$SC_REGION" --cluster "$cluster" --services "${names[@]}" \
      --query 'services[].[serviceName, desiredCount, runningCount, length(deployments), deployments[?status==`PRIMARY`] | [0].rolloutState]' \
      --output text 2> "$SC_TMP/wait.err") || { sc_redact < "$SC_TMP/wait.err"; sc_fail 1 "describe-services failed while waiting"; }
    stable=1
    while IFS=$'\t' read -r sname sdes srun sdeps sroll; do
      [ -n "$sname" ] || continue
      printf 'WAIT %s desired=%s running=%s deployments=%s rollout=%s\n' "$sname" "$sdes" "$srun" "$sdeps" "$sroll"
      if [ "$sroll" = "FAILED" ]; then sc_fail 1 "rollout of $sname FAILED; escalate to the human (incident)"; fi
      if [ "$sdes" != "$srun" ] || [ "$sdeps" != "1" ] || [ "$sroll" != "COMPLETED" ]; then stable=0; fi
    done <<< "$out"
    if [ "$stable" -eq 1 ]; then break; fi
    [ "$(date +%s)" -lt "$deadline" ] || sc_fail 6 "services not stable within $stability_s s; escalate to the human"
    sleep 15
  done
  sc_ok
fi

# --- verify -----------------------------------------------------------------------------------
sc_step verify
for role in "${roles[@]}"; do
  sname=$(sc_service_name "$environment" "$role")
  sc_capture live_td "${new_td[$role]}" aws ecs describe-services --region "$SC_REGION" --cluster "$cluster" \
    --services "$sname" --query 'services[0].taskDefinition' --output text
  [ "$live_td" = "${new_td[$role]}" ] || sc_fail 1 "$sname runs $live_td, expected ${new_td[$role]}"
  sc_capture live_image "$repo_uri:<target>" aws ecs describe-task-definition --region "$SC_REGION" --task-definition "$live_td" \
    --query "taskDefinition.containerDefinitions[?name=='$SC_CONTAINER_NAME'] | [0].image" --output text
  if [ -n "$to_sha" ] && [ "$SC_DRY_RUN" -eq 0 ] && [ "${live_image##*:}" != "$to_sha" ]; then
    sc_fail 1 "$sname image tag ${live_image##*:} is not $to_sha"
  fi
  sc_capture task_arns "" aws ecs list-tasks --region "$SC_REGION" --cluster "$cluster" --service-name "$sname" \
    --desired-status RUNNING --query 'taskArns' --output text
  if [ -n "$task_arns" ] && [ "$task_arns" != "None" ]; then
    # shellcheck disable=SC2086 # word splitting of the task ARN list is intended
    sc_capture task_rows "" aws ecs describe-tasks --region "$SC_REGION" --cluster "$cluster" --tasks $task_arns \
      --query "tasks[].[taskDefinitionArn, containers[?name=='$SC_CONTAINER_NAME'] | [0].image]" --output text
    while IFS=$'\t' read -r ttd timg; do
      [ -n "$ttd" ] || continue
      [ "$ttd" = "$live_td" ] && [ "$timg" = "$live_image" ] || sc_fail 1 "$sname still has a running task on $ttd / $timg"
    done <<< "$task_rows"
  fi
  echo "VERIFIED $role task-definition=$live_td image=$live_image" | sc_redact
done
sc_ok

# --- record -----------------------------------------------------------------------------------
sc_step record
{
  echo "rollback environment=$environment approval=$approval at=$(sc_now) caller=$caller_arn"
  for role in "${roles[@]}"; do echo "ROLLED-BACK $role from=${current_td[$role]} to=${new_td[$role]}"; done
} | sc_redact > "$SC_TMP/record.txt"
cat "$SC_TMP/record.txt"
if [ -n "$record_file" ]; then
  if [ "$SC_DRY_RUN" -eq 1 ]; then sc_info "would write the record to $record_file"; else cp "$SC_TMP/record.txt" "$record_file"; fi
fi
sc_ok
if [ "$SC_DRY_RUN" -eq 1 ]; then sc_result_ok "dry-run (nothing was changed)"; else sc_result_ok "${#changed[@]} service(s) rolled back"; fi
