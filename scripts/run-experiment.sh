#!/usr/bin/env bash
# run-experiment.sh: run ONE approved experiment manifest through a fixed, reviewed command
# (ScholarChain, Phase 13, work order I13-2; decision H13-6). Default is plan-only: it validates
# the manifest, prints its SHA-256 and the exact command, and runs nothing. Only --execute runs,
# and only with an approval file bound to that SHA-256.
#
# Executed by experiment-engineer or the human (docs/agents.md section 3; L2 after a recorded
# approval). It never executes a command string from the manifest: the manifest names one
# operation from a fixed allow-list, and this script maps it to a fixed command line whose
# arguments come only from schema-validated fields.
#
# Usage:
#   scripts/run-experiment.sh --manifest <file.json>                       (plan-only)
#   scripts/run-experiment.sh --manifest <file.json> --execute --approval-file <ref> [--dry-run]
#   scripts/run-experiment.sh --help
#
# Allowed operations (manifest field `operation`; schema scripts/schemas/experiment-manifest.schema.json):
#   smoke-local     scripts/smoke-test.sh --target local --base-url <parameters.baseUrl>
#                   --api-key-env <parameters.apiKeyEnv> [--question <parameters.question>]
#                   --total-timeout-seconds <min(600, limit)>. No cloud.
#   smoke-aws       scripts/smoke-test.sh --target aws ... --environment <environment>
#                   --git-sha <gitSha>. Ordinary API use of the deployed services; read-only AWS.
#   query-load      the bounded load function of this script: <parameters.requests> synchronous
#                   POST /v1/query requests by <parameters.concurrency> curl workers, questions in
#                   rotation, each bounded by requestTimeoutSeconds (default 35); raw per-request
#                   rows (worker, sequence, start epoch, HTTP status, total and first-byte seconds,
#                   X-Trace-Id) and a summary (status counts, p50/p95/p99, throughput). The API
#                   key is read from the variable named by parameters.apiKeyEnv, sent on curl's
#                   standard input, never printed. Target aws needs limits.estimatedCostUsd.
#   pipeline-watch  scripts/run-bounded-pipeline.sh --stage --cluster-id --environment
#                   --approval-ref <this approval file> --cost-cap-usd <limits.costCapUsd>
#                   --max-duration-minutes <limits.maxDurationMinutes> [--output-prefix]
#                   [--cluster-bound-minutes] --record-file <run folder>/pipeline-run-record.txt.
#                   That script computes the cluster's worst-case cost and refuses above the cap;
#                   it launches, resizes and terminates nothing.
# No operation changes capacity (EMR, ECS, autoscaling): capacity stays in reviewed Terraform and
# deploy.sh (P8).
#
# Approval file (--approval-file): a recorded file under docs/agent-runs/ (checked like every
# approval, scripts/lib/common.sh) that contains, each exactly once, on its own line:
#   format=scholarchain-experiment-approval/v1
#   experiment-id=<manifest experimentId>
#   manifest-sha256=<64-hex SHA-256 of the manifest file, as printed by the plan-only run>
#   approver=<name of the approving human>
#   expires=<YYYY-MM-DDTHH:MM:SSZ, UTC; the run must start before it>
#   cost-bound-usd=<dollars; must be >= limits.costCapUsd>
# Existence alone is refused: every field is checked, and any change of the manifest changes its
# SHA-256, which voids the approval.
#
# Steps (markers `STEP <name> BEGIN|OK|SKIP|FAIL`):
#   arguments   the manifest file exists; --execute needs --approval-file.
#   tools       python3, jq, git (query-load also curl).
#   manifest    python3 -I scripts/lib/manifest_validate.py (stdlib JSON Schema subset; unknown
#               keywords, duplicate keys and control characters fail closed); MANIFEST-SHA256.
#   limits      the operation's parameters inside limits (concurrency <= maxConcurrency,
#               requests <= maxRequests, pipeline-watch: maxDurationMinutes >= 10 and
#               costCapUsd >= 0.01, query-load aws: estimatedCostUsd <= costCapUsd).
#   command     prints PLAN-COMMAND (the exact fixed command) and the time bound.
#   plan-only   without --execute: prints the approval template and stops (exit 0).
#   approval    the approval file's fields (exit 3 on any mismatch or expiry).
#   source-tree clean tree and HEAD = gitSha (exit 3).
#   run-folder  <metrics.outputDir>/<experimentId>-<UTC stamp>/ is new and inside experiments/
#               or load-tests/ (no symlinks).
#   execute     the command, bounded by limits.maxDurationMinutes (portable watchdog
#               sc_with_timeout: SIGTERM, then SIGKILL 10 s later; `timeout` is not assumed),
#               output redacted to the console and to <run folder>/output.log.
#   record      <run folder>/run-record.txt: commit SHA, manifest SHA-256, approval, approver,
#               limits, Region, environment, dataset snapshot, operation and command, start and
#               end time (UTC), exit status, metric locations (run folder files, CloudWatch
#               namespaces and log groups with the time window to export). Every file of the
#               run folder is then made read-only (raw results are immutable, README Phase 15).
#               A failed run is recorded too, never discarded.
#
# --dry-run (with --execute): every check runs, a failing tree check is reported and the commands
# are still printed; the delegated script runs in its own --dry-run form (no AWS, no request), and
# query-load prints its first request only. Nothing is written.
#
# Exit status: 0 planned, or executed and the command succeeded; 1 the command or a check failed;
# 2 usage error; 3 refused (approval, expiry, cost bound, tree, SHA); 4 a tool or the key variable
# is missing; 6 the time bound was reached.
#
# end of help

# Tracing stays off: the query-load API key must never reach a trace line (as smoke-test.sh).
{ set +x; } 2> /dev/null
set -Eeuo pipefail
# shellcheck source=lib/common.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)/lib/common.sh"

readonly SCHEMA="$SC_REPO_ROOT/scripts/schemas/experiment-manifest.schema.json"
readonly VALIDATOR="$SC_LIB_DIR/manifest_validate.py"
readonly SCRIPTS_DIR="$SC_REPO_ROOT/scripts"

manifest="" approval_file="" execute=0
while [ "$#" -gt 0 ]; do
  case "$1" in
    --manifest) sc_need_value "$@"; manifest="$2"; shift 2 ;;
    --approval-file) sc_need_value "$@"; approval_file="$2"; shift 2 ;;
    --execute) execute=1; shift ;;
    --dry-run) SC_DRY_RUN=1; shift ;;
    -h | --help) sc_usage; exit 0 ;;
    *) sc_usage_error "unknown argument: $1" ;;
  esac
done

# --- arguments --------------------------------------------------------------------------------
sc_step arguments
[ -n "$manifest" ] || sc_usage_error "missing --manifest"
[ -f "$manifest" ] || sc_usage_error "--manifest $manifest is not a file"
if [ "$execute" -eq 1 ] && [ -z "$approval_file" ]; then
  sc_usage_error "--execute needs --approval-file (an approval bound to the manifest SHA-256)"
fi
if [ "$execute" -eq 0 ] && [ "$SC_DRY_RUN" -eq 1 ]; then
  sc_info "--dry-run without --execute is the plan-only run"
fi
manifest_abs="$(cd "$(dirname "$manifest")" && pwd -P)/$(basename "$manifest")"
sc_ok "manifest=$manifest_abs mode=$([ "$execute" -eq 1 ] && echo execute || echo plan-only)"

# --- tools ------------------------------------------------------------------------------------
sc_step tools
sc_require_tools python3 jq git
sc_ok

# --- manifest ---------------------------------------------------------------------------------
sc_step manifest "schema $SCHEMA"
sc_show 'RUN:' python3 -I "$VALIDATOR" "$SCHEMA" "$manifest_abs" --flatten
flat_rc=0
python3 -I "$VALIDATOR" "$SCHEMA" "$manifest_abs" --flatten > "$SC_TMP/flat.txt" 2> "$SC_TMP/flat.err" || flat_rc=$?
if [ "$flat_rc" -ne 0 ]; then
  sc_redact < "$SC_TMP/flat.err"
  sc_fail 1 "the manifest does not validate against the schema (errors above)"
fi
declare -A M=()
while IFS= read -r line; do
  M["${line%%=*}"]="${line#*=}"
done < "$SC_TMP/flat.txt"
manifest_sha=$(sc_sha256 "$manifest_abs")
echo "MANIFEST-SHA256 $manifest_sha $manifest_abs"
op="${M[operation]}"
exp_id="${M[experimentId]}"
sc_ok "experiment=$exp_id operation=$op environment=${M[environment]} git-sha=${M[gitSha]}"

# --- limits -----------------------------------------------------------------------------------
sc_step limits
max_min="${M[limits.maxDurationMinutes]}"
cap="${M[limits.costCapUsd]}"
timeout_s=$((max_min * 60))
case "$op" in
  query-load)
    [ "${M[parameters.concurrency]}" -le "${M[limits.maxConcurrency]}" ] || sc_fail 3 "REFUSED: parameters.concurrency ${M[parameters.concurrency]} exceeds limits.maxConcurrency ${M[limits.maxConcurrency]}"
    [ "${M[parameters.requests]}" -le "${M[limits.maxRequests]}" ] || sc_fail 3 "REFUSED: parameters.requests ${M[parameters.requests]} exceeds limits.maxRequests ${M[limits.maxRequests]}"
    case "${M[parameters.target]}:${M[parameters.baseUrl]}" in
      local:http://*) ;;
      aws:https://*)
        [ -n "${M[limits.estimatedCostUsd]+x}" ] || sc_fail 3 "REFUSED: query-load against aws needs limits.estimatedCostUsd (the human's estimate)"
        awk -v e="${M[limits.estimatedCostUsd]}" -v c="$cap" 'BEGIN { exit !(e <= c) }' \
          || sc_fail 3 "REFUSED: limits.estimatedCostUsd ${M[limits.estimatedCostUsd]} exceeds limits.costCapUsd $cap"
        ;;
      *) sc_fail 3 "REFUSED: parameters.target ${M[parameters.target]} does not match parameters.baseUrl" ;;
    esac
    ;;
  pipeline-watch)
    [ "$max_min" -ge 10 ] || sc_fail 3 "REFUSED: pipeline-watch needs limits.maxDurationMinutes >= 10 (run-bounded-pipeline.sh)"
    awk -v c="$cap" 'BEGIN { exit !(c >= 0.01) }' || sc_fail 3 "REFUSED: pipeline-watch needs limits.costCapUsd >= 0.01"
    ;;
  smoke-local | smoke-aws) ;;
  *) sc_fail 3 "REFUSED: operation '$op' is not in the allow-list" ;;
esac
sc_ok "max-duration=${max_min}min (${timeout_s}s) cost-cap=\$$cap max-concurrency=${M[limits.maxConcurrency]} max-requests=${M[limits.maxRequests]}"

# --- command ----------------------------------------------------------------------------------
sc_step command "fixed command for operation $op"
stamp=$(sc_stamp)
out_rel="${M[metrics.outputDir]}/$exp_id-$stamp"
run_dir="$SC_REPO_ROOT/$out_rel"
smoke_total=$timeout_s
if [ "$smoke_total" -gt 600 ]; then smoke_total=600; fi
cmd=()
case "$op" in
  smoke-local)
    cmd=("$SCRIPTS_DIR/smoke-test.sh" --target local --base-url "${M[parameters.baseUrl]}"
      --api-key-env "${M[parameters.apiKeyEnv]}" --total-timeout-seconds "$smoke_total")
    if [ -n "${M[parameters.question]+x}" ]; then cmd+=(--question "${M[parameters.question]}"); fi
    ;;
  smoke-aws)
    cmd=("$SCRIPTS_DIR/smoke-test.sh" --target aws --base-url "${M[parameters.baseUrl]}"
      --environment "${M[environment]}" --git-sha "${M[gitSha]}"
      --api-key-env "${M[parameters.apiKeyEnv]}" --total-timeout-seconds "$smoke_total")
    if [ -n "${M[parameters.question]+x}" ]; then cmd+=(--question "${M[parameters.question]}"); fi
    ;;
  pipeline-watch)
    cmd=("$SCRIPTS_DIR/run-bounded-pipeline.sh" --stage "${M[parameters.stage]}"
      --cluster-id "${M[parameters.clusterId]}" --environment "${M[environment]}"
      --approval-ref "${approval_file:-<approval file>}" --cost-cap-usd "$(awk -v c="$cap" 'BEGIN { printf "%.2f", c }')"
      --max-duration-minutes "$max_min")
    # A dry run creates no run folder, so its delegated dry run gets no record file.
    if [ "$SC_DRY_RUN" -eq 0 ]; then cmd+=(--record-file "$run_dir/pipeline-run-record.txt"); fi
    if [ -n "${M[parameters.outputPrefix]+x}" ]; then cmd+=(--output-prefix "${M[parameters.outputPrefix]}"); fi
    if [ -n "${M[parameters.clusterBoundMinutes]+x}" ]; then cmd+=(--cluster-bound-minutes "${M[parameters.clusterBoundMinutes]}"); fi
    ;;
  query-load)
    cmd=(query_load "$run_dir")
    ;;
esac
if [ "$SC_DRY_RUN" -eq 1 ] && [ "$op" != "query-load" ]; then cmd+=(--dry-run); fi
sc_show 'PLAN-COMMAND:' "${cmd[@]}"
if [ "$op" = "query-load" ]; then
  echo "PLAN-COMMAND detail: ${M[parameters.requests]} x POST ${M[parameters.baseUrl]}/v1/query, concurrency ${M[parameters.concurrency]}, request timeout ${M[parameters.requestTimeoutSeconds]:-35}s, ${M[parameters.questions.length]} question(s), key from \$${M[parameters.apiKeyEnv]}"
fi
echo "PLAN-BOUND ${timeout_s}s (limits.maxDurationMinutes) run-folder=$out_rel"
sc_ok

# --- plan-only --------------------------------------------------------------------------------
if [ "$execute" -eq 0 ]; then
  sc_step plan-only "nothing runs without --execute and an approval"
  cat << EOF
To approve this exact manifest, the human records a file under docs/agent-runs/ containing:
  format=scholarchain-experiment-approval/v1
  experiment-id=$exp_id
  manifest-sha256=$manifest_sha
  approver=<your name>
  expires=<YYYY-MM-DDTHH:MM:SSZ, UTC>
  cost-bound-usd=<dollars, at least $cap>
then runs: scripts/run-experiment.sh --manifest $manifest --execute --approval-file <that file>
EOF
  sc_skip "plan-only"
  sc_result_ok "plan-only experiment=$exp_id manifest-sha256=$manifest_sha (nothing ran)"
  exit 0
fi

first_local_failure=0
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

# --- approval ---------------------------------------------------------------------------------
sc_step approval "bound to manifest-sha256 $manifest_sha"
sc_check_approval "$approval_file" --approval-file
approval_abs="$SC_REPO_ROOT/$approval_file"
# Every field exactly once (checked here, not inside a command substitution, so a refusal ends
# the script), then read by approval_field <key>.
for key in format experiment-id manifest-sha256 approver expires cost-bound-usd; do
  n=$(grep -cE "^$key=" "$approval_abs" || true)
  [ "$n" = "1" ] || sc_fail 3 "REFUSED: the approval file must contain exactly one '$key=' line (found $n); existence alone is not an approval"
done
approval_field() {
  grep -E "^$1=" "$approval_abs" | sed "s/^$1=//" | tr -d '\r'
}
a_format=$(approval_field format)
a_exp=$(approval_field experiment-id)
a_sha=$(approval_field manifest-sha256)
a_approver=$(approval_field approver)
a_expires=$(approval_field expires)
a_bound=$(approval_field cost-bound-usd)
[ "$a_format" = "scholarchain-experiment-approval/v1" ] || sc_fail 3 "REFUSED: approval format '$a_format' is not scholarchain-experiment-approval/v1"
[ "$a_exp" = "$exp_id" ] || sc_fail 3 "REFUSED: the approval is for experiment '$a_exp', not '$exp_id'"
[ "$a_sha" = "$manifest_sha" ] || sc_fail 3 "REFUSED: the approval names manifest-sha256 $a_sha; this manifest is $manifest_sha (changed since approval?)"
printf '%s' "$a_approver" | grep -Eq '^[A-Za-z][A-Za-z .-]{1,79}$' || sc_fail 3 "REFUSED: approver '$a_approver' is not a name"
printf '%s' "$a_expires" | grep -Eq '^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z$' || sc_fail 3 "REFUSED: expires '$a_expires' is not YYYY-MM-DDTHH:MM:SSZ"
now_iso=$(sc_now)
# Same fixed-width UTC format on both sides, so string order is time order.
[[ "$now_iso" < "$a_expires" ]] || sc_fail 3 "REFUSED: the approval expired at $a_expires (now $now_iso)"
printf '%s' "$a_bound" | grep -Eq '^[0-9]{1,2}(\.[0-9]{1,2})?$' || sc_fail 3 "REFUSED: cost-bound-usd '$a_bound' is not dollars"
awk -v c="$cap" -v b="$a_bound" 'BEGIN { exit !(c <= b) }' || sc_fail 3 "REFUSED: limits.costCapUsd $cap exceeds the approved cost bound $a_bound"
sc_ok "approver=$a_approver expires=$a_expires cost-bound=\$$a_bound"

# --- source-tree ------------------------------------------------------------------------------
sc_step source-tree "clean tree and HEAD = gitSha"
porcelain=$(git -C "$SC_REPO_ROOT" status --porcelain)
head_sha=$(git -C "$SC_REPO_ROOT" rev-parse HEAD)
tree_ok=1
if [ -n "$porcelain" ]; then
  local_check_failed 3 "REFUSED: the source tree is dirty ($(printf '%s\n' "$porcelain" | wc -l | tr -d ' ') entries); experiments run a committed revision"
  tree_ok=0
fi
if [ "$head_sha" != "${M[gitSha]}" ]; then
  local_check_failed 3 "REFUSED: manifest gitSha ${M[gitSha]} is not HEAD ($head_sha)"
  tree_ok=0
fi
if [ "$tree_ok" -eq 1 ]; then sc_ok "HEAD=$head_sha, clean"; fi

# --- run-folder -------------------------------------------------------------------------------
sc_step run-folder "$out_rel"
[ ! -e "$run_dir" ] || sc_fail 3 "REFUSED: $out_rel exists; raw results are never overwritten"
top="${out_rel%%/*}"
if [ -L "$SC_REPO_ROOT/$top" ]; then sc_fail 3 "REFUSED: $top/ is a symlink"; fi
if [ "$SC_DRY_RUN" -eq 1 ]; then
  sc_info "would create $run_dir"
  sc_skip "dry run"
else
  mkdir -p "$run_dir"
  real_run=$(cd "$run_dir" && pwd -P)
  case "$real_run" in
    "$SC_REPO_ROOT/experiments/"* | "$SC_REPO_ROOT/load-tests/"*) ;;
    *) sc_fail 3 "REFUSED: the run folder resolves outside experiments/ and load-tests/ ($real_run)" ;;
  esac
  sc_ok
fi

# --- query-load (the reviewed load function) --------------------------------------------------
api_key=""
query_load() {
  local dir="$1" raw="$1/raw"
  local n="${M[parameters.requests]}" conc="${M[parameters.concurrency]}"
  local rt="${M[parameters.requestTimeoutSeconds]:-35}" url="${M[parameters.baseUrl]}"
  local nq="${M[parameters.questions.length]}" q w
  mkdir -p "$raw"
  for ((q = 0; q < nq; q++)); do
    jq -n --arg q "${M[parameters.questions.$q]}" '{question: $q, mode: "synchronous"}' > "$raw/question-$q.json"
  done
  for ((w = 0; w < conc; w++)); do
    (
      local i
      for ((i = w; i < n; i += conc)); do
        local body="$raw/question-$((i % nq)).json" t0 res="" trace
        t0=$(date +%s)
        # A failed request (timeout, refused) is recorded as status 000, never retried: a query
        # POST is not retried blindly (only safe idempotent actions are retried).
        res=$(printf 'Authorization: Bearer %s\n' "$api_key" | curl -sS -o /dev/null -D "$raw/w$w.headers" \
          -w '%{http_code},%{time_total},%{time_starttransfer}' --max-time "$rt" -H 'Accept: application/json' \
          -H 'Content-Type: application/json' -H @- --data-binary "@$body" "$url/v1/query" 2> /dev/null) || true
        case "$res" in [0-9][0-9][0-9],*) ;; *) res="000,$rt,0" ;; esac
        trace=$(tr -d '\r' < "$raw/w$w.headers" 2> /dev/null | sed -n 's/^[Xx]-[Tt]race-[Ii]d:[[:space:]]*//p' | tail -n 1)
        printf '%s,%s,%s,%s,%s\n' "$w" "$i" "$t0" "$res" "${trace:-none}" >> "$raw/worker-$w.csv"
        : > "$raw/w$w.headers"
      done
      rm -f "$raw/w$w.headers"
    ) &
  done
  wait
  { echo "worker,sequence,start_epoch_s,http_status,time_total_s,time_starttransfer_s,trace_id"; cat "$raw"/worker-*.csv; } > "$dir/requests.csv"
  rm -f "$raw"/worker-*.csv
  local total ok
  total=$(($(wc -l < "$dir/requests.csv") - 1))
  ok=$(awk -F, 'NR > 1 && $4 >= 200 && $4 < 300' "$dir/requests.csv" | wc -l | tr -d ' ')
  {
    echo "requests=$total ok_2xx=$ok"
    awk -F, 'NR > 1 { c[$4]++ } END { for (s in c) printf "status_%s=%d\n", s, c[s] }' "$dir/requests.csv" | sort
    tail -n +2 "$dir/requests.csv" | cut -d, -f5 | sort -n | awk '{ v[NR] = $1 } END {
      if (NR == 0) { print "latency none"; exit }
      split("50 95 99", p, " ")
      for (k = 1; k <= 3; k++) { i = int((p[k] / 100) * NR + 0.999999); if (i < 1) i = 1; if (i > NR) i = NR; printf "p%s_total_s=%s\n", p[k], v[i] }
      printf "max_total_s=%s\n", v[NR] }'
    awk -F, 'NR > 1 { if (min == "" || $3 < min) min = $3; e = $3 + $5; if (e > max) max = e } END { if (max > min) printf "wall_s=%.1f throughput_rps=%.3f\n", max - min, (NR - 1) / (max - min) }' "$dir/requests.csv"
  } > "$dir/summary.txt"
  cat "$dir/summary.txt"
  # Always returns 0 (a non-zero return inside the watchdog's background job would fire the ERR
  # trap there); the caller compares requests and ok_2xx in summary.txt.
  return 0
}

# --- execute ----------------------------------------------------------------------------------
sc_step execute "$op, bound ${timeout_s}s"
start_iso=$(sc_now)
rc=0
if [ "$op" = "query-load" ]; then
  key_env="${M[parameters.apiKeyEnv]}"
  case "$-" in *x*) { set +x; } 2> /dev/null; sc_fail 2 "REFUSED: shell tracing is on while the API key is held" ;; esac
  api_key="${!key_env-}"
  if [ -z "$api_key" ] && [ "$SC_DRY_RUN" -eq 0 ]; then sc_fail 4 "the environment variable $key_env (API key, scope query) is not set"; fi
  sc_register_secret "$api_key"
  if [ "$SC_DRY_RUN" -eq 0 ]; then sc_require_tools curl; fi
fi
if [ "$SC_DRY_RUN" -eq 1 ]; then
  if [ "$op" = "query-load" ]; then
    echo "DRY-RUN: curl -sS -o /dev/null -D <headers> -w %{http_code},%{time_total},%{time_starttransfer} --max-time ${M[parameters.requestTimeoutSeconds]:-35} -H 'Accept: application/json' -H 'Content-Type: application/json' -H @- --data-binary @<question-0.json> ${M[parameters.baseUrl]}/v1/query   (x${M[parameters.requests]}, ${M[parameters.concurrency]} workers; standard input: the Authorization header, never printed)"
    sc_skip "dry run"
  else
    # The delegated script runs in its own --dry-run form (cmd ends with --dry-run).
    sc_show 'RUN:' bash "${cmd[@]}"
    sc_with_timeout "$timeout_s" bash "${cmd[@]}" || rc=$?
    if [ "$rc" -eq 0 ]; then sc_ok "delegated dry run exit 0"; else printf 'STEP execute FAIL exit=%s delegated dry run\n' "$rc"; fi
  fi
else
  sc_show 'RUN:' "${cmd[@]}"
  if [ "$op" = "query-load" ]; then
    { sc_with_timeout "$timeout_s" "${cmd[@]}" 2>&1 && echo 0 > "$SC_TMP/exec.rc" || echo "$?" > "$SC_TMP/exec.rc"; } | sc_redact | tee "$run_dir/output.log" || true
  else
    { sc_with_timeout "$timeout_s" bash "${cmd[@]}" 2>&1 && echo 0 > "$SC_TMP/exec.rc" || echo "$?" > "$SC_TMP/exec.rc"; } | sc_redact | tee "$run_dir/output.log" || true
  fi
  rc=$(cat "$SC_TMP/exec.rc" 2> /dev/null || echo 1)
  if [ "$rc" = "0" ] && [ "$op" = "query-load" ]; then
    # Every request must be a 2xx for the run to pass; failures stay in requests.csv.
    ql_line=$(head -n 1 "$run_dir/summary.txt" 2> /dev/null || echo "requests=unknown ok_2xx=none")
    ql_n="${ql_line#requests=}" ql_n="${ql_n%% *}" ql_ok="${ql_line##*ok_2xx=}"
    if [ "$ql_n" != "$ql_ok" ]; then rc=1; fi
  fi
  if [ "$rc" = "0" ]; then sc_ok; else printf 'STEP execute FAIL exit=%s (the record follows)\n' "$rc"; fi
fi
end_iso=$(sc_now)

# --- record -----------------------------------------------------------------------------------
sc_step record "$out_rel/run-record.txt"
{
  echo "format=scholarchain-experiment-run-record/v1"
  echo "experiment-id=$exp_id"
  echo "manifest=$manifest_abs"
  echo "manifest-sha256=$manifest_sha"
  echo "approval-file=$approval_file approver=$a_approver expires=$a_expires cost-bound-usd=$a_bound"
  echo "commit-sha=$head_sha tree=$([ -z "$porcelain" ] && echo clean || echo dirty)"
  echo "region=$SC_REGION environment=${M[environment]}"
  echo "dataset-snapshot=${M[datasetSnapshot]}"
  echo "operation=$op"
  printf 'command='; printf '%q ' "${cmd[@]}"; echo
  echo "limits max-duration-minutes=$max_min cost-cap-usd=$cap max-concurrency=${M[limits.maxConcurrency]} max-requests=${M[limits.maxRequests]} estimated-cost-usd=${M[limits.estimatedCostUsd]:-none}"
  echo "start=$start_iso end=$end_iso exit-status=$rc dry-run=$SC_DRY_RUN"
  echo "metrics run-folder=$out_rel files=output.log,run-record.txt$([ "$op" = "query-load" ] && echo ",requests.csv,summary.txt")$([ "$op" = "pipeline-watch" ] && echo ",pipeline-run-record.txt")"
  for ((k = 0; k < ${M[metrics.cloudwatchNamespaces.length]:-0}; k++)); do
    echo "metrics cloudwatch-namespace=${M[metrics.cloudwatchNamespaces.$k]} window=$start_iso/$end_iso region=$SC_REGION"
  done
  for ((k = 0; k < ${M[metrics.logGroups.length]:-0}; k++)); do
    echo "metrics log-group=${M[metrics.logGroups.$k]} window=$start_iso/$end_iso region=$SC_REGION"
  done
} | sc_redact > "$SC_TMP/run-record.txt"
cat "$SC_TMP/run-record.txt"
if [ "$SC_DRY_RUN" -eq 1 ]; then
  sc_info "would write $out_rel/run-record.txt and make the run folder read-only"
  sc_skip "dry run"
else
  cp "$SC_TMP/run-record.txt" "$run_dir/run-record.txt"
  chmod -R a-w "$run_dir"
  sc_ok "run folder made read-only"
fi

if [ "$first_local_failure" -ne 0 ]; then
  printf 'RESULT %s FAIL exit=%s dry-run: a local check failed (FAIL lines above)\n' "$SC_SCRIPT" "$first_local_failure"
  exit "$first_local_failure"
fi
if [ "$rc" != "0" ]; then
  SC_STEP=execute
  if [ "$rc" = "143" ] || [ "$rc" = "137" ]; then sc_fail 6 "the run exceeded ${timeout_s}s and was stopped (record written)"; fi
  sc_fail 1 "the command exited $rc (record written)"
fi
sc_result_ok "experiment=$exp_id manifest-sha256=$manifest_sha$([ "$SC_DRY_RUN" -eq 1 ] && echo ' dry-run')"
