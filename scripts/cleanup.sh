#!/usr/bin/env bash
# cleanup.sh: HUMAN-ONLY teardown of one ScholarChain environment, in two separate runs:
# first LIST (saved destroy plans in full, object, image and item counts), then DELETE only the
# listed plans, confirmed by their combined checksum (ScholarChain, Phase 12, work order I12-3;
# README sections 6 and 14.10).
#
# *** HUMAN-ONLY. No agent runs this script (docs/agents.md section 3.3; the guard also blocks
# every agent from running it). The script enforces this itself: ***
#   - it refuses (exit 3) when the environment looks like an agent or automation: any variable
#     whose name starts with CLAUDE (for example CLAUDECODE, CLAUDE_CODE_ENTRYPOINT,
#     CLAUDE_PROJECT_DIR) or ANTHROPIC_, or any of AGENT_TYPE, AGENT_ID, SCHOLARCHAIN_AGENT, CI,
#     GITHUB_ACTIONS. Which variables an agent session sets is not fully documented [U]; this is a
#     tripwire, not a proof of humanity;
#   - it requires --i-am-the-human and --environment in both runs;
#   - the delete run also requires an interactive terminal on standard input and standard output,
#     and --confirm-plan-checksum naming the checksum that the list run printed.
#
# Usage:
#   1. List (deletes nothing; stops after listing):
#      scripts/cleanup.sh --i-am-the-human --environment course --plans-dir <private folder> \
#        [--var-file <private course.tfvars>] [--root-var-file ROOT=FILE]... [--include-base]
#      --var-file goes to foundation, network, identity, data, neptune, runtime, workflow and
#      observability; --root-var-file gives one root its own file instead (for example
#      emr-run=<run.auto.tfvars copy> or storage-it=<file with trusted_principal_arns>).
#   2. Delete (a separate run, after reviewing every listed plan):
#      scripts/cleanup.sh --i-am-the-human --environment course --plans-dir <same folder> \
#        --confirm-plan-checksum <CLEANUP-PLAN-SHA256 from step 1> [--include-base]
#   scripts/cleanup.sh --help | --dry-run (prints the list-run commands, runs none)
#
# Roots, in destroy order (the reverse of the dependency order, README section 14.10 step 3):
#   emr-run, observability, workflow, runtime, neptune, identity, data, network, foundation,
#   neptune-it, storage-it, and base only with --include-base. A root without local state is
#   skipped and listed as such.
#   Leftover state (review R-P12-1 n2): a root that was already destroyed can keep a non-empty
#   terraform.tfstate with no resources. "Has state" means only a non-empty state file (the
#   script never reads state contents), so such a root counts as "applied" and is planned again.
#   Its destroy plan then fails at a variable without a default (for example emr-run's required
#   run variables) and the list run stops. The human then passes --root-var-file ROOT=FILE for
#   that root, or skips that root (this script has no skip option and changes no state; how a
#   leftover state is handled is the human's own decision, outside this script), and lists again
#   in a new --plans-dir.
#
# List run (steps `STEP <name> BEGIN|OK|SKIP|FAIL`):
#   caller-check   the agent markers above; --i-am-the-human.
#   arguments      --plans-dir exists, is outside the repository, and holds no earlier
#                  cleanup manifest (choose a new folder per list run).
#   caller         aws sts get-caller-identity (read-only), ARN printed with the account redacted.
#   inventory      read-only counts: objects in the base run bucket, images in the ECR
#                  repository, approximate items per DynamoDB table of the environment, vector
#                  indexes of the environment's vector bucket, and ACTIVE task-definition
#                  revisions of the six scholarchain-<env>-<role> families (O13-4: `runtime`
#                  keeps them on destroy, skip_destroy = true; the human deregisters and deletes
#                  them by hand after the runtime destroy, README section 14.10).
#   destroy-plans  per root with state: terraform plan -destroy -out=<plans>/cleanup-<root>.tfplan,
#                  the FULL output printed and saved (.plan.log), the plan text saved (.plan.txt),
#                  PLAN-COUNTS and the plan file SHA-256.
#   blockers       the base bucket must be empty before base can be destroyed (force_destroy is
#                  false) and the ECR repository must hold no image before runtime can be
#                  (force_delete is false). Emptying them is data deletion outside any plan and
#                  is NOT done by this script: the human empties them (README sections 6.2 and
#                  14.10) and lists again.
#   manifest       <plans>/cleanup-manifest.txt: "<sha256>  <plan file>" per root in destroy
#                  order. CLEANUP-PLAN-SHA256 = SHA-256 of the manifest. The run then STOPS.
# Delete run: caller-check; terminal; the manifest is at most 60 minutes old; its SHA-256 equals
#   --confirm-plan-checksum; every plan file still has its listed SHA-256; the blockers are
#   re-checked; then, root by root in destroy order, terraform apply of that saved destroy plan
#   (nothing else; a stale plan is refused by Terraform); the first failure stops the run. Then
#   the read-only checks of README section 14.10 step 4 are printed for the human.
# Images, bucket objects and task-definition revisions are never deleted or deregistered by this
# script.
#
# Preservation rules (work order I13-2; README Phase 13 item 9), printed as PRESERVE lines by the
# list run (step preservation) and repeated by the delete run:
#   state     cleanup.sh never deletes a terraform.tfstate or its .backup; the destroy leaves an
#             empty state per root as the record of what existed. The delete run checks after
#             each root that its state file still exists (STATE-PRESERVED, or a WARN).
#   plans     every destroy plan, plan text, plan log and apply log stays in --plans-dir (outside
#             the repository), with the manifest and its checksum.
#   logs      the CloudWatch log groups of runtime (services) and workflow (state machine) are
#             deleted with their roots: export what must be kept FIRST (archive-evidence.sh
#             --metrics-file / --run-record). EMR logs are in the base bucket and survive unless
#             --include-base (and then only after the human emptied the bucket).
#   reports   docs/agent-runs/**, docs/incidents/**, releases/**, experiments/**, load-tests/**
#             and README evidence are repository files; this script never writes the repository.
#   revisions ECS task-definition revisions stay ACTIVE (skip_destroy, O13-4; inventory above).
#
# Rollback behaviour: there is none. A delete run is irreversible for the data it destroys
# (DynamoDB tables, vectors, the Neptune cluster, the secret after its recovery window). If a
# root fails mid-run, the run stops; earlier roots are gone, later roots keep their resources;
# the human lists again in a new --plans-dir. Recovery means new reviewed plans and applies of
# the roots (empty stores) and reloading data from preserved S3 evidence; a previous deployment
# is restored with deploy.sh only after runtime is applied again.
#
# Exit status: 0 listed (list run) or every listed plan applied (delete run); 1 a command failed;
# 2 usage error; 3 refused (agent marker, no flag, no terminal, checksum mismatch, stale or
# changed plans, blockers); 4 a tool is missing.
#
# end of help

set -Eeuo pipefail
# shellcheck source=lib/common.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)/lib/common.sh"

readonly DESTROY_ORDER=(emr-run observability workflow runtime neptune identity data network foundation neptune-it storage-it base)
readonly MANIFEST_MAX_AGE_S=3600

human_flag=0 environment="" plans_dir="" confirm="" include_base=0
var_files=() root_var_args=()
declare -A root_var_file=()
while [ "$#" -gt 0 ]; do
  case "$1" in
    --i-am-the-human) human_flag=1; shift ;;
    --environment) sc_need_value "$@"; environment="$2"; shift 2 ;;
    --plans-dir) sc_need_value "$@"; plans_dir="$2"; shift 2 ;;
    --var-file) sc_need_value "$@"; var_files+=("$2"); shift 2 ;;
    --root-var-file) sc_need_value "$@"; root_var_args+=("$2"); shift 2 ;;
    --confirm-plan-checksum) sc_need_value "$@"; confirm="$2"; shift 2 ;;
    --include-base) include_base=1; shift ;;
    --dry-run) SC_DRY_RUN=1; shift ;;
    -h | --help) sc_usage; exit 0 ;;
    *) sc_usage_error "unknown argument: $1" ;;
  esac
done

# --- caller-check -----------------------------------------------------------------------------
sc_step caller-check "human-only"
markers=""
while IFS= read -r name; do
  case "$name" in
    CLAUDE* | ANTHROPIC_* | AGENT_TYPE | AGENT_ID | SCHOLARCHAIN_AGENT | CI | GITHUB_ACTIONS) markers="$markers $name" ;;
  esac
done < <(compgen -e)
if [ -n "$markers" ]; then
  sc_fail 3 "REFUSED: the environment looks like an agent or automation (set:$markers). cleanup.sh is human-only; run it from your own terminal."
fi
[ "$human_flag" -eq 1 ] || sc_fail 3 "REFUSED: --i-am-the-human is required (cleanup is human-only, docs/agents.md section 3.3)"
sc_ok

# --- arguments --------------------------------------------------------------------------------
sc_step arguments
[ -n "$environment" ] || sc_usage_error "missing --environment"
sc_check_environment "$environment"
[ -n "$plans_dir" ] || sc_usage_error "missing --plans-dir"
[ -d "$plans_dir" ] || sc_fail 1 "--plans-dir does not exist: $plans_dir"
plans_abs=$(cd "$plans_dir" && pwd -P)
case "$plans_abs/" in "$SC_REPO_ROOT"/*) sc_fail 3 "REFUSED: --plans-dir is inside the repository" ;; esac
if [ -n "$confirm" ]; then
  mode="delete"
  printf '%s' "$confirm" | grep -Eq '^[0-9a-f]{64}$' || sc_usage_error "--confirm-plan-checksum must be the 64-hex CLEANUP-PLAN-SHA256"
  [ "${#var_files[@]}" -eq 0 ] || sc_usage_error "--var-file belongs to the list run; the delete run applies the saved plans only"
  [ "$SC_DRY_RUN" -eq 0 ] || sc_usage_error "--dry-run applies to the list run only"
else
  mode="list"
fi
tf_dir="${SCHOLARCHAIN_TF_DIR:-$SC_REPO_ROOT/infra/terraform}"
manifest="$plans_abs/cleanup-manifest.txt"
var_args=()
for f in "${var_files[@]+"${var_files[@]}"}"; do
  [ -f "$f" ] || sc_fail 1 "--var-file not found: $f"
  var_args+=("-var-file=$(cd "$(dirname "$f")" && pwd -P)/$(basename "$f")")
done
for p in "${root_var_args[@]+"${root_var_args[@]}"}"; do
  r="${p%%=*}" f="${p#*=}"
  [ "$r" != "$p" ] || sc_usage_error "--root-var-file must be ROOT=FILE"
  case " ${DESTROY_ORDER[*]} " in *" $r "*) ;; *) sc_usage_error "--root-var-file: unknown root '$r'" ;; esac
  [ -f "$f" ] || sc_fail 1 "--root-var-file $r: file not found: $f"
  [ "$mode" = "list" ] || sc_usage_error "--root-var-file belongs to the list run"
  root_var_file[$r]="$(cd "$(dirname "$f")" && pwd -P)/$(basename "$f")"
done
roots=()
for r in "${DESTROY_ORDER[@]}"; do
  if [ "$r" = "base" ] && [ "$include_base" -eq 0 ]; then continue; fi
  roots+=("$r")
done
sc_ok "mode=$mode environment=$environment roots=${roots[*]}"

sc_step tools
if [ "$SC_DRY_RUN" -eq 1 ]; then sc_skip "dry run (would require terraform aws)"; else sc_require_tools terraform aws; sc_ok; fi

# blockers: prints the counts that block a destroy; returns the number of blockers.
bucket_name=""
check_blockers() {
  local blockers=0 n
  if [ "$include_base" -eq 1 ] && [ -n "$bucket_name" ]; then
    sc_capture n "0" aws s3api list-objects-v2 --region "$SC_REGION" --bucket "$bucket_name" \
      --query 'length(Contents || `[]`)' --output text
    echo "BLOCKER-CHECK base bucket $bucket_name objects=$n"
    if [ "$SC_DRY_RUN" -eq 0 ] && [ "$n" != "0" ]; then
      echo "BLOCKER base: bucket $bucket_name holds $n object(s); the human fetches what must be kept and empties it (README section 6.2), then lists again"
      blockers=$((blockers + 1))
    fi
  fi
  if [ -s "$tf_dir/runtime/terraform.tfstate" ]; then
    if sc_try_capture n "0" aws ecr describe-images --region "$SC_REGION" --repository-name "$(sc_repo_name "$environment")" \
      --query 'length(imageDetails)' --output text; then
      echo "BLOCKER-CHECK runtime repository $(sc_repo_name "$environment") images=$n"
      if [ "$SC_DRY_RUN" -eq 0 ] && [ "$n" != "0" ]; then
        echo "BLOCKER runtime: repository $(sc_repo_name "$environment") holds $n image(s) (force_delete = false); the human deletes them, then lists again"
        blockers=$((blockers + 1))
      fi
    else
      echo "BLOCKER-CHECK runtime repository: $SC_LAST_ERR"
    fi
  fi
  return "$blockers"
}

# print_preservation: the preservation rules of the help text, as greppable lines (I13-2).
print_preservation() {
  local r
  for r in "${roots[@]}"; do
    if [ -s "$tf_dir/$r/terraform.tfstate" ]; then
      echo "PRESERVE state $r: infra/terraform/$r/terraform.tfstate is kept (never deleted by cleanup.sh)"
    fi
  done
  echo "PRESERVE plans: destroy plans, plan texts, plan and apply logs, the manifest and its checksum stay in $plans_abs"
  echo "PRESERVE logs: the runtime and workflow CloudWatch log groups are DELETED with their roots; export what must be kept first (archive-evidence.sh); EMR logs stay in the base bucket unless --include-base"
  echo "PRESERVE reports: docs/agent-runs, docs/incidents, releases, experiments and load-tests are repository files; cleanup.sh never writes the repository"
  echo "PRESERVE revisions: ECS task-definition revisions stay ACTIVE (skip_destroy; INVENTORY above)"
  echo "ROLLBACK none: deleting is irreversible for tables, vectors, the Neptune cluster and the secret; recovery is new reviewed applies plus a reload from preserved evidence"
}

# ============================== LIST =============================================================
if [ "$mode" = "list" ]; then
  sc_step manifest-free "a new plans folder per list run"
  [ ! -e "$manifest" ] || sc_fail 3 "REFUSED: $manifest exists; use a new --plans-dir for a new list run"
  sc_ok

  sc_step caller "read-only"
  sc_capture caller_arn "arn:aws:sts::<account>:assumed-role/<role>/<session>" \
    aws sts get-caller-identity --region "$SC_REGION" --query Arn --output text
  sc_ok "caller=$caller_arn region=$SC_REGION"

  sc_step inventory "read-only counts"
  if [ -s "$tf_dir/base/terraform.tfstate" ] || [ "$SC_DRY_RUN" -eq 1 ]; then
    sc_capture bucket_name "scholarchain-emr-run-<suffix>" terraform -chdir="$tf_dir/base" output -raw bucket_name
    sc_capture n_obj "<n>" aws s3api list-objects-v2 --region "$SC_REGION" --bucket "$bucket_name" \
      --query 'length(Contents || `[]`)' --output text
    echo "INVENTORY s3://$bucket_name objects=$n_obj" | sc_redact
  fi
  if sc_try_capture n_img "<n>" aws ecr describe-images --region "$SC_REGION" --repository-name "$(sc_repo_name "$environment")" \
    --query 'length(imageDetails)' --output text; then
    echo "INVENTORY ecr $(sc_repo_name "$environment") images=$n_img"
  else
    echo "INVENTORY ecr $(sc_repo_name "$environment") not found or not readable"
  fi
  for suffix in run-ledger entity-link-cache query-session evidence-bundle artifact-registry researcher-metric-cache; do
    table="$SC_PROJECT-$environment-$suffix"
    if sc_try_capture items "<n>" aws dynamodb describe-table --region "$SC_REGION" --table-name "$table" \
      --query 'Table.ItemCount' --output text; then
      echo "INVENTORY dynamodb $table items~=$items (approximate, updated about every 6 hours)"
    else
      echo "INVENTORY dynamodb $table not found"
    fi
  done
  if sc_try_capture idx "<names>" aws s3vectors list-indexes --region "$SC_REGION" --vector-bucket-name "$SC_PROJECT-$environment-vectors" \
    --query 'indexes[].indexName' --output text; then
    echo "INVENTORY s3vectors $SC_PROJECT-$environment-vectors indexes: ${idx:-none}"
  else
    echo "INVENTORY s3vectors $SC_PROJECT-$environment-vectors not found or not readable"
  fi
  # O13-4 (H13-8): `runtime` sets skip_destroy = true, so its destroy plan only removes the task
  # definitions from state and every revision stays ACTIVE after the destroy. Read-only count per
  # family; nothing is deregistered or deleted here (README section 14.10 gives the human-only
  # step). A retained revision has no charge [U] but keeps the image reference and role ARNs.
  retained_total=0
  for role in "${SC_ROLES[@]}"; do
    family=$(sc_service_name "$environment" "$role")
    if sc_try_capture n_rev "<n>" aws ecs list-task-definitions --region "$SC_REGION" --family-prefix "$family" \
      --status ACTIVE --query "length(taskDefinitionArns[?contains(@, ':task-definition/$family:')])" --output text; then
      echo "INVENTORY ecs task-definition family $family active-revisions=$n_rev (kept after a runtime destroy: skip_destroy)" | sc_redact
      if sc_is_int "$n_rev"; then retained_total=$((retained_total + n_rev)); fi
    else
      echo "INVENTORY ecs task-definition family $family not readable: $SC_LAST_ERR"
    fi
  done
  echo "INVENTORY ecs active task-definition revisions total=$retained_total (after the runtime destroy the human deregisters and deletes them by hand, README section 14.10; this script never does)"
  sc_ok

  sc_step preservation "what this cleanup keeps, and what to export first"
  print_preservation
  sc_ok

  sc_step destroy-plans "full output of every destroy plan follows"
  planned=()
  for r in "${roots[@]}"; do
    if [ "$SC_DRY_RUN" -eq 0 ] && [ ! -s "$tf_dir/$r/terraform.tfstate" ]; then
      echo "ROOT $r: no local state, nothing to destroy (skipped)"
      continue
    fi
    stem="$plans_abs/cleanup-$r"
    echo "== ROOT $r =="
    sc_run terraform -chdir="$tf_dir/$r" init -input=false -no-color
    plan_args=(-destroy -input=false -no-color -lock-timeout=60s "-out=$stem.tfplan")
    if [ -n "${root_var_file[$r]+x}" ]; then
      plan_args+=("-var-file=${root_var_file[$r]}")
    else
      case "$r" in
        foundation | network | identity | data | neptune | runtime | workflow | observability)
          plan_args+=("${var_args[@]+"${var_args[@]}"}")
          ;;
      esac
    fi
    sc_run_tee "$stem.plan.log" terraform -chdir="$tf_dir/$r" plan "${plan_args[@]}"
    if [ "$SC_DRY_RUN" -eq 1 ]; then
      sc_show 'DRY-RUN:' terraform -chdir="$tf_dir/$r" show -no-color "$stem.tfplan"
      planned+=("$r")
      continue
    fi
    terraform -chdir="$tf_dir/$r" show -no-color "$stem.tfplan" > "$stem.plan.txt"
    summary=$(grep -E '^Plan: [0-9]+ to add, [0-9]+ to change, [0-9]+ to destroy' "$stem.plan.txt" | tail -n 1 || true)
    if [ -z "$summary" ] && grep -q '^No changes\.' "$stem.plan.txt"; then summary="Plan: 0 to add, 0 to change, 0 to destroy."; fi
    [ -n "$summary" ] || sc_fail 1 "no Plan: line in $stem.plan.txt"
    echo "PLAN-COUNTS root=$r $summary"
    echo "PLAN-SHA256 $(sc_sha256 "$stem.tfplan") $stem.tfplan"
    planned+=("$r")
  done
  sc_ok "${#planned[@]} destroy plan(s)"

  sc_step blockers
  rc=0
  check_blockers || rc=$?
  if [ "$rc" -gt 0 ]; then sc_fail 3 "REFUSED: $rc blocker(s) above; resolve them, then list again in a new --plans-dir"; fi
  sc_ok "none"

  sc_step manifest
  if [ "$SC_DRY_RUN" -eq 1 ]; then
    sc_info "would write $manifest with one '<sha256>  cleanup-<root>.tfplan' line per root and print CLEANUP-PLAN-SHA256"
    sc_skip "dry run"
    sc_result_ok "dry-run list (nothing planned or deleted)"
    exit 0
  fi
  [ "${#planned[@]}" -gt 0 ] || { sc_ok "no root has state; nothing to delete"; sc_result_ok "nothing to clean up"; exit 0; }
  : > "$manifest"
  for r in "${planned[@]}"; do
    printf '%s  %s\n' "$(sc_sha256 "$plans_abs/cleanup-$r.tfplan")" "cleanup-$r.tfplan" >> "$manifest"
  done
  printf 'environment=%s include-base=%s listed-at=%s\n' "$environment" "$include_base" "$(sc_now)" > "$plans_abs/cleanup-manifest.meta"
  cat "$manifest"
  manifest_sha=$(sc_sha256 "$manifest")
  echo "CLEANUP-PLAN-SHA256 $manifest_sha"
  sc_ok
  cat << EOF
== STOPPED after listing. Nothing was deleted. ==
Review every destroy plan above (also in $plans_abs/cleanup-<root>.plan.txt). Deleting is
irreversible: tables, vectors, the Neptune cluster, the secret (recovery window) and every listed
resource are destroyed. To delete exactly these plans, within 60 minutes, from your own terminal:
  scripts/cleanup.sh --i-am-the-human --environment $environment --plans-dir $plans_abs \\
    --confirm-plan-checksum $manifest_sha$([ "$include_base" -eq 1 ] && printf ' --include-base')
EOF
  sc_result_ok "listed ${#planned[@]} root(s); CLEANUP-PLAN-SHA256=$manifest_sha"
  exit 0
fi

# ============================== DELETE ===========================================================
sc_step terminal "interactive terminal required for deletion"
if [ ! -t 0 ] || [ ! -t 1 ]; then
  sc_fail 3 "REFUSED: the delete run needs an interactive terminal on standard input and output (human-only)"
fi
sc_ok

sc_step verify-manifest
[ -f "$manifest" ] || sc_fail 3 "REFUSED: no $manifest; run the list step first (cleanup never deletes without listing)"
[ -f "$plans_abs/cleanup-manifest.meta" ] || sc_fail 3 "REFUSED: no cleanup-manifest.meta next to the manifest"
grep -q "^environment=$environment include-base=$include_base " "$plans_abs/cleanup-manifest.meta" \
  || sc_fail 3 "REFUSED: the manifest was listed for another environment or --include-base setting: $(cat "$plans_abs/cleanup-manifest.meta")"
now=$(date +%s)
# Modification time (review R-P12-1 n1): GNU stat first (`-c %Y`; on BSD/macOS `-c` is an
# invalid option and fails), then BSD stat (`-f %m`; on GNU `-f` means file-system mode, which can
# succeed with non-numeric output). Each result must be an integer; anything else fails closed.
mtime=""
if mt_out=$(stat -c %Y "$manifest" 2> /dev/null) && sc_is_int "$mt_out"; then
  mtime="$mt_out"
elif mt_out=$(stat -f %m "$manifest" 2> /dev/null) && sc_is_int "$mt_out"; then
  mtime="$mt_out"
else
  sc_fail 3 "REFUSED: cannot read the modification time of $manifest as an integer (neither GNU 'stat -c %Y' nor BSD 'stat -f %m' worked); the age limit cannot be checked"
fi
[ $((now - mtime)) -le "$MANIFEST_MAX_AGE_S" ] || sc_fail 3 "REFUSED: the listing is older than 60 minutes; list again in a new --plans-dir"
actual=$(sc_sha256 "$manifest")
[ "$actual" = "$confirm" ] || sc_fail 3 "REFUSED: --confirm-plan-checksum $confirm does not equal the manifest SHA-256 $actual"
delete_roots=()
while read -r sha file; do
  [ -n "$sha" ] || continue
  [ -f "$plans_abs/$file" ] || sc_fail 3 "REFUSED: $file listed in the manifest is missing"
  [ "$(sc_sha256 "$plans_abs/$file")" = "$sha" ] || sc_fail 3 "REFUSED: $file changed since the listing"
  r="${file#cleanup-}"
  r="${r%.tfplan}"
  delete_roots+=("$r")
done < "$manifest"
sc_ok "manifest $actual matches; roots: ${delete_roots[*]}"

sc_step blockers "re-checked before deleting"
if [ -s "$tf_dir/base/terraform.tfstate" ]; then
  bucket_name=$(terraform -chdir="$tf_dir/base" output -raw bucket_name 2> /dev/null || true)
fi
rc=0
check_blockers || rc=$?
if [ "$rc" -gt 0 ]; then sc_fail 3 "REFUSED: $rc blocker(s) above"; fi
sc_ok

sc_step delete "saved destroy plans, in destroy order"
print_preservation
for r in "${delete_roots[@]}"; do
  echo "== DELETE ROOT $r (plan $(sc_sha256 "$plans_abs/cleanup-$r.tfplan")) =="
  sc_run_tee "$plans_abs/cleanup-$r.apply.log" terraform -chdir="$tf_dir/$r" apply -input=false -no-color "$plans_abs/cleanup-$r.tfplan"
  echo "DELETED-ROOT $r"
  # Preservation check (I13-2): the state file stays as the record of the destroyed root.
  if [ -f "$tf_dir/$r/terraform.tfstate" ]; then
    echo "STATE-PRESERVED $r infra/terraform/$r/terraform.tfstate"
  else
    sc_warn "the state file of $r is missing after its destroy; keep $plans_abs/cleanup-$r.apply.log as the record"
  fi
done
sc_ok

cat << EOF
== Read-only checks for the human (README sections 6.3 and 14.10 step 4) ==
  aws ecs list-clusters --region $SC_REGION
  aws neptune describe-db-clusters --region $SC_REGION
  aws ec2 describe-vpc-endpoints --region $SC_REGION --filters Name=tag:project,Values=$SC_PROJECT
  aws dynamodb list-tables --region $SC_REGION
  aws s3vectors list-vector-buckets --region $SC_REGION
  aws ecr describe-repositories --region $SC_REGION
  aws ecs list-task-definitions --region $SC_REGION --family-prefix $SC_PROJECT-$environment- --status ACTIVE
    (revisions kept by skip_destroy; the human-only deregister and delete step is README section 14.10)
  Billing, one day later.
EOF
sc_result_ok "deleted roots: ${delete_roots[*]}"
