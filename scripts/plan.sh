#!/usr/bin/env bash
# plan.sh: saved `terraform plan` of ONE named root, in the documented dependency order
# (ScholarChain, Phase 12, work order I12-3). It NEVER applies: it has no apply path at all, and
# applying a reviewed plan file stays a separate human-run step (D2, P12).
#
# Usage:
#   scripts/plan.sh --root <root> --plans-dir <private folder outside the repository> \
#     [--var-file <file>]... [--var NAME=VALUE]... [--skip-init] [--timeout-seconds N] [--dry-run]
#   scripts/plan.sh --list-order
#   scripts/plan.sh --help
#
# Roots in plan order, with the roots each one reads (infra/terraform/PLANNING.md sections 1, 3):
#   base | foundation | network (base) | identity (base) | storage-it (base) | data (base)
#   neptune-it (base, storage-it) | emr-run (base) | neptune (base, network, data)
#   runtime (network, identity, base, neptune) | workflow (identity) | observability (network)
#
# Credentials: read-only planning credentials are the caller's responsibility (the human's own
# session or the approved read-only planning profile, PLANNING.md). The script prints the caller
# ARN (account redacted) so that the human can confirm it before reviewing.
#
# Steps (markers `STEP <name> BEGIN|OK|SKIP|FAIL`):
#   environment   refuses (exit 3) if the environment could turn this run into anything other
#                 than a plain plan: any TF_CLI_ARGS or TF_CLI_ARGS_<command> variable is set, any
#                 TF_* variable value names apply, destroy or auto-approve, or any variable name
#                 contains APPLY or AUTO_APPROVE (for example SCHOLARCHAIN_APPLY=1).
#   arguments     the root is known; --plans-dir exists and is outside the repository; each
#                 --var-file exists; each --var is NAME=VALUE with NAME an identifier.
#   dependencies  every root that this root reads has a non-empty local state file (it was
#                 applied by the human). Otherwise exit 4 and the order to follow; no stub, no
#                 defaults, no invented input (PLANNING.md section 2). Not checked under --dry-run.
#                 Leftover state (review R-P12-1 n2): a dependency that the human destroyed can
#                 keep a non-empty terraform.tfstate with no resources and no outputs. This check
#                 counts it as "applied" (it never reads state contents), so the dependent plan
#                 then fails at its remote-state read or at a variable without a default. The
#                 human then passes the missing values with --var-file (cleanup.sh: --root-var-file)
#                 or skips that root (applies the dependency again first, or does not plan it).
#   caller        aws sts get-caller-identity (read-only), ARN printed with the account redacted.
#   init          terraform init -input=false (local backend, lock file kept); --skip-init skips.
#   plan          terraform plan -input=false -lock-timeout=60s -out=<plans>/<root>-<UTC>.tfplan;
#                 the FULL output is printed and saved as <root>-<UTC>.plan.log. Bounded by
#                 --timeout-seconds (default 1800).
#   show          terraform show -no-color of the plan file, saved as <root>-<UTC>.plan.txt.
#   counts        prints "PLAN-COUNTS root=<root> add=A change=C destroy=D" from the plan text:
#                 the "Plan: A to add, C to change, D to destroy" line, or zeros for "No changes.".
#                 [U] An outputs-only plan is assumed to print "Changes to Outputs:" and no
#                 "Plan:" or "No changes." line (Terraform text form, not verified against the
#                 pinned terraform): it gives zero counts plus an "OUTPUTS-CHANGE root=<root>"
#                 line, and exit 0 for every root except base (see stateful). A plan text with
#                 none of the three markers fails closed (exit 1). (T12-2 F2)
#   checksum      SHA-256 of the plan file, printed and saved as <root>-<UTC>.tfplan.sha256.
#   stateful      every resource that the plan destroys or replaces is listed; a destroy or
#                 replace of a stateful type is a FAIL marker for review (exit 5):
#                 aws_s3_bucket, aws_dynamodb_table, aws_neptune_cluster,
#                 aws_neptune_cluster_instance, aws_s3vectors_vector_bucket, aws_s3vectors_index,
#                 aws_ecr_repository, aws_secretsmanager_secret, aws_secretsmanager_secret_version,
#                 aws_sqs_queue (in-flight messages), aws_cloudwatch_log_group (evidence logs).
#                 Root base (review R-P12-1 m1; PLANNING.md stop condition "any base change"):
#                 the live Phase 6 VPC, subnet, bucket, roles, instance profile, security groups,
#                 S3 endpoint and spark-events marker are reused, so for --root base ANY change of
#                 ANY resource type (create, update in place, destroy, replace, move, import, a
#                 data read during apply, or a change to outputs) prints one
#                 `BASE-CHANGE address=<address> action="<action>"` line per address and is a FAIL
#                 marker for review (exit 5). A plan with non-zero counts but no parsed address
#                 prints `BASE-CHANGE counts ...` and also exits 5. Only "No changes." passes.
#                 Every other root keeps the stateful-type rule above.
#   record        (work order I13-2, H13-7) writes the plan record, also when the stateful step
#                 flags the plan (exit 5 follows the record):
#                   <root>-<UTC>.plan-record.txt           PRIVATE: the full target account ID;
#                                                          stays in --plans-dir
#                   <root>-<UTC>.plan-record.redacted.txt  account IDs redacted (sc_redact);
#                                                          the copy that may go under docs/agent-runs/
#                                                          (archive-evidence.sh --plans-dir takes
#                                                          only this one and the .sha256 file)
#                 Fields: format, root, plan file and PLAN-SHA256 (64-hex, never altered by the
#                 redaction, SWO-11 m1), commit SHA and whether the tree was clean, Region, target
#                 account and caller ARN, planned-at, PLAN-COUNTS, variable file names, one
#                 IAM-CHANGE line per aws_iam_* address that the plan creates, updates, destroys or
#                 replaces, with IAM-ACTIONS (the service:Action strings shown in that resource's
#                 block; heuristic, condition keys such as aws:SourceAccount can appear), and one
#                 STATEFUL-ACTION line per stateful-type address with any action. The console
#                 shows only the redacted record.
# The plan file and its text stay in --plans-dir (never the repository). Only the checksum and the
# reviewed summary go under docs/agent-runs/ (PLANNING.md section 4). The JSON form of the plan is
# never written: it can hold sensitive values in plain text.
#
# --dry-run prints every AWS and Terraform command it would run and runs none of them (no AWS, no
# Terraform). It still runs the read-only local checks: `git rev-parse HEAD` and
# `git status --porcelain` for the commit provenance, and the argument and folder checks.
# Override for tests: SCHOLARCHAIN_TF_DIR (default <repository>/infra/terraform).
#
# Every failure, a usage error included, ends with `STEP <step> FAIL exit=<code>` and one
# `RESULT plan.sh FAIL exit=<code> step=<step>` line (step `main` during argument parsing).
#
# Exit status: 0 plan saved and no stateful destroy or replace (root base: no change at all);
# 1 a command failed; 2 usage error; 3 refused by the environment check; 4 a dependency has no
# state or a tool is missing; 5 the plan destroys or replaces a stateful resource, or changes
# anything in root base (review); 6 the plan exceeded --timeout-seconds.
#
# end of help

set -Eeuo pipefail
# shellcheck source=lib/common.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)/lib/common.sh"

readonly PLAN_ORDER=(base foundation network identity storage-it data neptune-it emr-run neptune runtime workflow observability)
# Data-holding types (T12-1 D1, decision O12-5): an SQS queue holds in-flight messages and a log
# group holds evidence logs, so their destroy or replace is flagged too (a review flag only).
readonly STATEFUL_TYPES=(aws_s3_bucket aws_dynamodb_table aws_neptune_cluster aws_neptune_cluster_instance aws_s3vectors_vector_bucket aws_s3vectors_index aws_ecr_repository aws_secretsmanager_secret aws_secretsmanager_secret_version aws_sqs_queue aws_cloudwatch_log_group)

deps_of() {
  case "$1" in
    base | foundation) echo "" ;;
    network | identity | storage-it | data | emr-run) echo "base" ;;
    neptune-it) echo "base storage-it" ;;
    neptune) echo "base network data" ;;
    runtime) echo "network identity base neptune" ;; # Phase 13 M1: bucket and Neptune endpoint
    workflow) echo "identity" ;;
    observability) echo "network" ;;
    *) return 1 ;;
  esac
}

print_order() {
  local i=1 r d
  echo "Plan order (PLANNING.md sections 1 and 3; a root is plannable only after the human applied every root it reads):"
  for r in "${PLAN_ORDER[@]}"; do
    d=$(deps_of "$r")
    printf '  %2d  %-14s reads: %s\n' "$i" "$r" "${d:-none}"
    i=$((i + 1))
  done
}

root="" plans_dir="" skip_init=0 timeout_s=1800
var_files=() vars=()
while [ "$#" -gt 0 ]; do
  case "$1" in
    --root) sc_need_value "$@"; root="$2"; shift 2 ;;
    --plans-dir) sc_need_value "$@"; plans_dir="$2"; shift 2 ;;
    --var-file) sc_need_value "$@"; var_files+=("$2"); shift 2 ;;
    --var) sc_need_value "$@"; vars+=("$2"); shift 2 ;;
    --skip-init) skip_init=1; shift ;;
    --timeout-seconds) sc_need_value "$@"; timeout_s="$2"; shift 2 ;;
    --dry-run) SC_DRY_RUN=1; shift ;;
    --list-order) print_order; exit 0 ;;
    -h | --help) sc_usage; exit 0 ;;
    *) sc_usage_error "unknown argument: $1" ;;
  esac
done

# --- environment ------------------------------------------------------------------------------
sc_step environment "no apply, destroy or extra CLI arguments in the environment"
while IFS= read -r name; do
  value="${!name-}"
  case "$name" in
    TF_CLI_ARGS*)
      if [ -n "$value" ]; then sc_fail 3 "REFUSED: $name is set; plan.sh runs plain plans only (unset it)"; fi
      ;;
  esac
  upper_name=$(printf '%s' "$name" | tr '[:lower:]' '[:upper:]')
  case "$upper_name" in
    *APPLY* | *AUTO_APPROVE*)
      if [ -n "$value" ]; then sc_fail 3 "REFUSED: the environment names an apply ($name is set); plan.sh never applies"; fi
      ;;
  esac
  case "$name" in
    TF_*)
      lower_value=$(printf '%s' "$value" | tr '[:upper:]' '[:lower:]')
      case "$lower_value" in
        *apply* | *destroy* | *auto-approve*) sc_fail 3 "REFUSED: $name names apply, destroy or auto-approve" ;;
      esac
      ;;
  esac
done < <(compgen -e)
sc_ok

# --- arguments --------------------------------------------------------------------------------
sc_step arguments
[ -n "$root" ] || sc_usage_error "missing --root"
[ -n "$plans_dir" ] || sc_usage_error "missing --plans-dir"
deps=$(deps_of "$root") || sc_usage_error "unknown root '$root' (see --list-order)"
sc_is_int "$timeout_s" && [ "$timeout_s" -ge 60 ] && [ "$timeout_s" -le 3600 ] \
  || sc_usage_error "--timeout-seconds must be 60..3600"
tf_dir="${SCHOLARCHAIN_TF_DIR:-$SC_REPO_ROOT/infra/terraform}"
root_dir="$tf_dir/$root"
[ -d "$root_dir" ] || sc_fail 1 "root folder not found: $root_dir"
[ -d "$plans_dir" ] || sc_fail 1 "--plans-dir does not exist: $plans_dir (create a private folder outside the repository)"
plans_abs=$(cd "$plans_dir" && pwd -P)
case "$plans_abs/" in
  "$SC_REPO_ROOT"/*) sc_fail 3 "REFUSED: --plans-dir $plans_abs is inside the repository; plan files stay outside it (PLANNING.md)" ;;
esac
var_args=()
for f in "${var_files[@]+"${var_files[@]}"}"; do
  [ -f "$f" ] || sc_fail 1 "--var-file not found: $f"
  var_args+=("-var-file=$(cd "$(dirname "$f")" && pwd -P)/$(basename "$f")")
done
for v in "${vars[@]+"${vars[@]}"}"; do
  printf '%s' "$v" | grep -Eq '^[A-Za-z_][A-Za-z0-9_]*=' || sc_usage_error "--var must be NAME=VALUE (got '$v')"
  var_args+=("-var=$v")
done
stamp=$(sc_stamp)
stem="$plans_abs/$root-$stamp"
plan_file="$stem.tfplan"
# Commit provenance for the plan record (read-only git; "unknown" outside a git checkout).
commit_sha=$(git -C "$SC_REPO_ROOT" rev-parse HEAD 2> /dev/null || echo unknown)
if porcelain=$(git -C "$SC_REPO_ROOT" status --porcelain 2> /dev/null); then
  if [ -z "$porcelain" ]; then tree_state="clean"; else tree_state="dirty($(printf '%s\n' "$porcelain" | wc -l | tr -d ' ') entries)"; fi
else
  tree_state="unknown"
fi
sc_ok "root=$root reads=[${deps:-none}] plan-file=$plan_file commit=$commit_sha tree=$tree_state"

# --- dependencies -----------------------------------------------------------------------------
sc_step dependencies
print_order
if [ "$SC_DRY_RUN" -eq 1 ]; then
  for d in $deps; do sc_info "would check that $tf_dir/$d/terraform.tfstate exists and is not empty"; done
  sc_skip "dry run"
else
  for d in $deps; do
    if [ ! -s "$tf_dir/$d/terraform.tfstate" ]; then
      sc_fail 4 "PREREQUISITE: root '$d' has no local state; the human plans and applies '$d' first (PLANNING.md section 3). No stub or default is used."
    fi
    sc_info "dependency $d has local state"
  done
  sc_ok
fi

# --- caller -----------------------------------------------------------------------------------
sc_step caller "read-only"
if [ "$SC_DRY_RUN" -eq 0 ]; then sc_require_tools terraform aws; fi
sc_capture caller_arn "arn:aws:sts::<account>:assumed-role/<role>/<session>" \
  aws sts get-caller-identity --region "$SC_REGION" --query Arn --output text
# The target account is the caller's account (field 5 of the ARN); printed redacted only.
target_account=$(printf '%s' "$caller_arn" | cut -d: -f5)
if [ "$SC_DRY_RUN" -eq 0 ]; then
  printf '%s' "$target_account" | grep -Eq '^[0-9]{12}$' || sc_fail 1 "cannot read the target account from the caller ARN"
fi
sc_ok "caller=$caller_arn account=$target_account region=$SC_REGION"

# --- init -------------------------------------------------------------------------------------
sc_step init
if [ "$skip_init" -eq 1 ]; then
  sc_skip "--skip-init"
else
  sc_run terraform -chdir="$root_dir" init -input=false -no-color
  sc_ok
fi

# --- plan -------------------------------------------------------------------------------------
sc_step plan "full output follows and is saved to $stem.plan.log"
if [ "$SC_DRY_RUN" -eq 1 ]; then
  sc_show 'DRY-RUN:' terraform -chdir="$root_dir" plan -input=false -no-color -lock-timeout=60s "-out=$plan_file" "${var_args[@]+"${var_args[@]}"}"
  sc_skip "dry run"
else
  sc_show 'RUN:' terraform -chdir="$root_dir" plan -input=false -no-color -lock-timeout=60s "-out=$plan_file" "${var_args[@]+"${var_args[@]}"}"
  rc=0
  { sc_with_timeout "$timeout_s" terraform -chdir="$root_dir" plan -input=false -no-color -lock-timeout=60s "-out=$plan_file" "${var_args[@]+"${var_args[@]}"}" 2>&1 \
    && echo 0 > "$SC_TMP/plan.rc" || echo "$?" > "$SC_TMP/plan.rc"; } | tee "$stem.plan.log" | sc_redact || true
  rc=$(cat "$SC_TMP/plan.rc" 2> /dev/null || echo 1)
  if [ "$rc" = "143" ] || [ "$rc" = "137" ]; then sc_fail 6 "terraform plan exceeded $timeout_s s and was stopped (output above, saved in $stem.plan.log)"; fi
  if [ "$rc" != "0" ]; then sc_fail "$rc" "terraform plan exited $rc (output above, saved in $stem.plan.log)"; fi
  [ -s "$plan_file" ] || sc_fail 1 "terraform plan exited 0 but wrote no plan file $plan_file"
  sc_ok "plan file $plan_file"
fi

# --- show -------------------------------------------------------------------------------------
sc_step show "saved to $stem.plan.txt"
if [ "$SC_DRY_RUN" -eq 1 ]; then
  sc_show 'DRY-RUN:' terraform -chdir="$root_dir" show -no-color "$plan_file"
  sc_skip "dry run"
else
  sc_show 'RUN:' terraform -chdir="$root_dir" show -no-color "$plan_file"
  terraform -chdir="$root_dir" show -no-color "$plan_file" > "$stem.plan.txt" 2> "$SC_TMP/show.err" \
    || { sc_redact < "$SC_TMP/show.err"; sc_fail 1 "terraform show failed"; }
  sc_ok "$(wc -l < "$stem.plan.txt" | tr -d ' ') lines"
fi

# --- counts -----------------------------------------------------------------------------------
sc_step counts
outputs_only=0
if [ "$SC_DRY_RUN" -eq 1 ]; then
  sc_skip "dry run"
else
  summary=$(grep -E '^Plan: [0-9]+ to add, [0-9]+ to change, [0-9]+ to destroy' "$stem.plan.txt" | tail -n 1 || true)
  if [ -n "$summary" ]; then
    add=$(printf '%s' "$summary" | sed -E 's/^Plan: ([0-9]+) to add.*/\1/')
    change=$(printf '%s' "$summary" | sed -E 's/.* ([0-9]+) to change.*/\1/')
    destroy=$(printf '%s' "$summary" | sed -E 's/.* ([0-9]+) to destroy.*/\1/')
  elif grep -q '^No changes\.' "$stem.plan.txt"; then
    add=0 change=0 destroy=0
  elif grep -q '^Changes to Outputs:' "$stem.plan.txt"; then
    # Outputs-only plan (T12-2 F2; text form [U]): no resource change, so the counts are zero.
    # Root base still fails at the stateful step (BASE-CHANGE address=outputs, exit 5).
    add=0 change=0 destroy=0 outputs_only=1
  else
    sc_fail 1 "no 'Plan:', 'No changes.' or 'Changes to Outputs:' line in $stem.plan.txt"
  fi
  echo "PLAN-COUNTS root=$root add=$add change=$change destroy=$destroy"
  if [ "$outputs_only" -eq 1 ]; then echo "OUTPUTS-CHANGE root=$root (outputs only; no resource change)"; fi
  sc_ok
fi

# --- checksum ---------------------------------------------------------------------------------
sc_step checksum
if [ "$SC_DRY_RUN" -eq 1 ]; then
  sc_show 'DRY-RUN:' shasum -a 256 "$plan_file"
  sc_skip "dry run"
else
  plan_sha=$(sc_sha256 "$plan_file")
  printf '%s  %s\n' "$plan_sha" "$(basename "$plan_file")" > "$plan_file.sha256"
  echo "PLAN-SHA256 $plan_sha $plan_file"
  sc_ok
fi

# --- stateful ---------------------------------------------------------------------------------
if [ "$root" = "base" ]; then
  sc_step stateful "destroy or replace of a stateful resource type; root base: any change at all"
else
  sc_step stateful "destroy or replace of a stateful resource type"
fi
flagged=0
if [ "$SC_DRY_RUN" -eq 1 ]; then
  sc_skip "dry run"
else
  while IFS='|' read -r address action; do
    [ -n "$address" ] || continue
    type=$(printf '%s' "$address" | sed -E 's/^(module\.[A-Za-z0-9_-]+(\[[^]]*\])?\.)*//; s/^data\.//; s/\..*$//')
    is_stateful=0
    for t in "${STATEFUL_TYPES[@]}"; do if [ "$t" = "$type" ]; then is_stateful=1; fi; done
    if [ "$is_stateful" -eq 1 ]; then
      echo "STATEFUL-DESTROY-OR-REPLACE address=$address type=$type action=\"$action\""
      flagged=$((flagged + 1))
    else
      echo "DESTROY-OR-REPLACE address=$address type=$type action=\"$action\""
    fi
  done < <(sed -nE 's/^[[:space:]]*# (.+) (will be destroyed|must be replaced|will be replaced.*)$/\1|\2/p' "$stem.plan.txt")
fi

# Root base (R-P12-1 m1): any change of any resource type is a review failure.
base_changes=0
if [ "$SC_DRY_RUN" -eq 0 ] && [ "$root" = "base" ]; then
  while IFS='|' read -r address action; do
    [ -n "$address" ] || continue
    echo "BASE-CHANGE address=$address action=\"$action\""
    base_changes=$((base_changes + 1))
  done < <(sed -nE 's/^[[:space:]]*# (.+) (will be created|will be updated in-place|will be destroyed|must be replaced|will be replaced.*|has moved to .+|will be imported|will be read during apply.*)$/\1|\2/p' "$stem.plan.txt")
  if grep -q '^Changes to Outputs:' "$stem.plan.txt"; then
    echo "BASE-CHANGE address=outputs action=\"Changes to Outputs\""
    base_changes=$((base_changes + 1))
  fi
  if [ "$base_changes" -eq 0 ] && [ $((add + change + destroy)) -gt 0 ]; then
    echo "BASE-CHANGE counts add=$add change=$change destroy=$destroy (no address parsed from the plan text)"
    base_changes=1
  fi
fi

# --- record -----------------------------------------------------------------------------------
# I13-2 / H13-7: the private record keeps the full account; the redacted copy and the console do
# not. Written before the exit-5 review flags below, so a flagged plan still has its record.
sc_step record "plan record (private) and its redacted copy"
record_private="$stem.plan-record.txt"
record_redacted="$stem.plan-record.redacted.txt"
# resource_actions <plan text>: "<address>|<action>" for every resource header line.
resource_actions() {
  sed -nE 's/^[[:space:]]*# (.+) (will be created|will be updated in-place|will be destroyed|must be replaced|will be replaced.*)$/\1|\2/p' "$1"
}
# iam_actions <plan text> <address>: the service:Action strings inside that resource's block.
iam_actions() {
  awk -v addr="$2" '
    /^[[:space:]]*# .* (will be|must be|has moved)/ { inblk = (index($0, "# " addr " ") > 0) }
    inblk { while (match($0, /"[a-z0-9-]+:[A-Za-z0-9*]+"/)) { s = substr($0, RSTART + 1, RLENGTH - 2); if (!(s in seen)) { seen[s] = 1; out = out (out == "" ? "" : ",") s }; $0 = substr($0, RSTART + RLENGTH) } }
    END { print out }
  ' "$1"
}
if [ "$SC_DRY_RUN" -eq 1 ]; then
  sc_info "would write $record_private (full account) and $record_redacted (account redacted)"
  sc_info "fields: format root plan-file plan-sha256 commit-sha tree region target-account caller-arn planned-at counts var-files IAM-CHANGE IAM-ACTIONS STATEFUL-ACTION"
  sc_skip "dry run"
else
  # R-P13 n1: the private record (full account) is created under umask 077, so it never exists
  # with wider permissions; an existing record from an earlier run is narrowed before it is
  # rewritten. The umask is restored right after, and the chmod below stays.
  saved_umask=$(umask)
  umask 077
  if [ -e "$record_private" ]; then chmod 600 "$record_private"; fi
  {
    echo "format=scholarchain-plan-record/v1"
    echo "root=$root"
    echo "plan-file=$(basename "$plan_file")"
    echo "plan-sha256=$plan_sha"
    echo "commit-sha=$commit_sha"
    echo "tree=$tree_state"
    echo "region=$SC_REGION"
    echo "target-account=$target_account"
    echo "caller-arn=$caller_arn"
    echo "planned-at=$(sc_now)"
    echo "counts add=$add change=$change destroy=$destroy outputs-only=$outputs_only"
    for f in "${var_files[@]+"${var_files[@]}"}"; do echo "var-file=$(basename "$f")"; done
    n_iam=0 n_stateful=0
    while IFS='|' read -r address action; do
      [ -n "$address" ] || continue
      type=$(printf '%s' "$address" | sed -E 's/^(module\.[A-Za-z0-9_-]+(\[[^]]*\])?\.)*//; s/^data\.//; s/\..*$//')
      case "$type" in
        aws_iam_*)
          echo "IAM-CHANGE address=$address type=$type action=\"$action\""
          echo "IAM-ACTIONS address=$address actions=$(iam_actions "$stem.plan.txt" "$address")"
          n_iam=$((n_iam + 1))
          ;;
      esac
      for t in "${STATEFUL_TYPES[@]}"; do
        if [ "$t" = "$type" ]; then
          echo "STATEFUL-ACTION address=$address type=$type action=\"$action\""
          n_stateful=$((n_stateful + 1))
        fi
      done
    done < <(resource_actions "$stem.plan.txt")
    echo "summary iam-changes=$n_iam stateful-actions=$n_stateful stateful-destroy-or-replace=$flagged base-changes=$base_changes"
  } > "$record_private"
  umask "$saved_umask"
  chmod 600 "$record_private"
  sc_redact < "$record_private" > "$record_redacted"
  sc_redact < "$record_private"
  echo "PLAN-RECORD private=$record_private redacted=$record_redacted"
  sc_ok
fi
# The review verdict below belongs to the stateful step.
SC_STEP=stateful

cat << EOF
== Review and checksum procedure (human; PLANNING.md sections 4 and 5) ==
  1. Review the full plan text above (also in $stem.plan.txt): counts, every IAM document, no
     destroy or replace of a stateful resource, Region $SC_REGION, tags, no secret value.
  2. Record the PLAN-SHA256 line with the approval under docs/agent-runs/, with the redacted plan
     record $stem.plan-record.redacted.txt (the .plan-record.txt with the full account stays private).
  3. Immediately before applying, recompute: shasum -a 256 $plan_file
     and compare it with the record. Applying the saved plan is human-only (D2); this script
     never does it. A plan made before another apply is stale and Terraform refuses it.
EOF

if [ "$flagged" -gt 0 ]; then
  sc_fail 5 "REVIEW: $flagged stateful resource(s) destroyed or replaced (STATEFUL-DESTROY-OR-REPLACE lines above); do not apply without an explicit human decision"
fi
if [ "$base_changes" -gt 0 ]; then
  sc_fail 5 "REVIEW: root base would change ($base_changes BASE-CHANGE line(s) above); any base change is a stop condition (PLANNING.md); do not apply without an explicit human decision"
fi
if [ "$SC_DRY_RUN" -eq 0 ]; then sc_ok "none"; fi
sc_result_ok "root=$root${plan_sha:+ plan-sha256=$plan_sha}"
