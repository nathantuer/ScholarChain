#!/usr/bin/env bash
# smoke-test.sh: bounded, read-only smoke test of the deployed ScholarChain services (ScholarChain,
# Phase 12, work order I12-3). It changes no infrastructure. The one authenticated POST /v1/query
# is ordinary API use: the services store that query's session, evidence and audit records as for
# any client request.
#
# Usage:
#   scripts/smoke-test.sh --target aws --base-url https://<api-id>.execute-api.us-east-2.amazonaws.com \
#     --environment course --git-sha <40-hex deployed sha> \
#     [--api-key-env SCHOLARCHAIN_SMOKE_API_KEY] [--question "<text>"] [--allow-no-evidence] \
#     [--total-timeout-seconds 180] [--request-timeout-seconds 35] [--dry-run]
#   scripts/smoke-test.sh --target local --base-url http://127.0.0.1:8080 [same key and question options]
#
# The API key is read from the environment variable named by --api-key-env (default
# SCHOLARCHAIN_SMOKE_API_KEY). It must carry the scopes `query` and `read`. It is never printed,
# never put on a command line (curl reads the Authorization header from standard input) and is
# redacted from every printed response. Shell tracing is switched off at the start, so that an
# inherited SHELLOPTS=xtrace or `bash -x` cannot print it either.
#
# Checks (markers `STEP <name> BEGIN|OK|SKIP|FAIL`), every response must carry an X-Trace-Id
# header of the form run1:<uuid>:
#   ops-endpoints  target aws: GET /healthz, /readyz and /metrics through the ingress return 404,
#                  because the HTTP API routes only the public routes (network/ingress.tf; H12-A15:
#                  ops endpoints and metrics are never public). Liveness and readiness of the tasks
#                  are shown by the ECS check below and by the authenticated query.
#                  target local: GET /healthz = 200 {"status":"ok"}, GET /readyz = 200
#                  {"status":"ready"}, GET /metrics without a key = 401.
#   auth-required  POST /v1/query without a key = 401.
#   query          authenticated POST /v1/query {"question", "mode": "synchronous"} with a fresh
#                  Idempotency-Key (smoke-<UTC stamp>-<16 random hex>; not a secret) = 200 with
#                  a qp1: queryId; a 202 is followed by GET /v1/jobs/{jobId} until SUCCEEDED
#                  (bounded) and GET /v1/jobs/{jobId}/result = 200.
#   idempotency    (work order I13-2; OpenAPI parameter IdempotencyKey, 24 h retention)
#                  replay: the same key and the same body again = the first status (200 or
#                  202), header Idempotent-Replayed: true, and the same queryId (200) or jobId
#                  (202); a 409 IDEMPOTENCY_IN_PROGRESS (retryable) is retried every 3 s within
#                  the total bound. conflict: the same key with a different body (the question
#                  plus " (idempotency conflict check)") = 409 with error IDEMPOTENCY_CONFLICT,
#                  retryable false. This is also the expected error path besides the 401s. Each
#                  request is an ordinary API call: the replay stores nothing new, and the
#                  conflict is refused before any query runs.
#   evidence       GET /v1/queries/{queryId}/evidence = 200 with the same queryId, then
#                  GET /v1/evidence/{first evidenceId} = 200 with that evidenceId. No evidence item
#                  fails unless --allow-no-evidence (an abstention can have none).
#   revision       target aws only (read-only AWS): every one of the six ECS services runs a task
#                  definition whose image tag equals --git-sha, and query-api, jobs-api and
#                  evidence-api have at least one running task.
# Every request is bounded by --request-timeout-seconds (default 35; the gateway's limit is 30 s)
# and the whole run by --total-timeout-seconds (default 180, max 600; exit 6).
#
# --dry-run prints every request and AWS command and sends none.
#
# Exit status: 0 every check passed; 1 a check failed; 2 usage error; 4 the key variable is unset
# or a tool is missing; 6 the time bound was reached.
#
# end of help

# Tracing stays off for the whole run, so that the API key never reaches a trace line, even when
# the caller exported SHELLOPTS=xtrace or ran `bash -x` (T12-1 D4). This is the first command, so
# nothing before it can expand the key; only the trace of this `set +x` itself is discarded.
{ set +x; } 2> /dev/null
set -Eeuo pipefail
# shellcheck source=lib/common.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)/lib/common.sh"

readonly TRACE_RE='^run1:[0-9a-f-]{36}$'
target="" base_url="" environment="" git_sha="" key_env="SCHOLARCHAIN_SMOKE_API_KEY"
question="How many coauthors does Alice Archer have?" allow_no_evidence=0
total_s=180 request_s=35
while [ "$#" -gt 0 ]; do
  case "$1" in
    --target) sc_need_value "$@"; target="$2"; shift 2 ;;
    --base-url) sc_need_value "$@"; base_url="$2"; shift 2 ;;
    --environment) sc_need_value "$@"; environment="$2"; shift 2 ;;
    --git-sha) sc_need_value "$@"; git_sha="$2"; shift 2 ;;
    --api-key-env) sc_need_value "$@"; key_env="$2"; shift 2 ;;
    --question) sc_need_value "$@"; question="$2"; shift 2 ;;
    --allow-no-evidence) allow_no_evidence=1; shift ;;
    --total-timeout-seconds) sc_need_value "$@"; total_s="$2"; shift 2 ;;
    --request-timeout-seconds) sc_need_value "$@"; request_s="$2"; shift 2 ;;
    --dry-run) SC_DRY_RUN=1; shift ;;
    -h | --help) sc_usage; exit 0 ;;
    *) sc_usage_error "unknown argument: $1" ;;
  esac
done

# --- arguments --------------------------------------------------------------------------------
# Every check below is on the whole string (R-P14-2 mi2): a bash [[ =~ ]] match, whose ^ and $
# anchor the whole value (no REG_NEWLINE), after an explicit-character-set `case` and a length
# bound. A line-based `printf | grep` would accept `<valid url>\n<other host>`, and that whole
# string would reach curl with the Bearer key. A refused value is never echoed.
readonly SMOKE_AWS_URL_RE='^https://[a-z0-9]{6,16}\.execute-api\.us-east-2\.amazonaws\.com$'
readonly SMOKE_LOCAL_URL_RE='^http://(127\.0\.0\.1|localhost):[0-9]{2,5}$'
readonly SMOKE_KEY_ENV_RE='^[A-Z_][A-Z0-9_]{0,127}$'
# smoke_url_ok <value> <regex>: 0 when the value is 1..512 characters, all of A-Z a-z 0-9 . _ ~ / : -
# (no query string, fragment, userinfo, whitespace or control character), and the whole value
# matches <regex>.
smoke_url_ok() {
  local v="$1" re="$2"
  [ "${#v}" -ge 1 ] && [ "${#v}" -le 512 ] || return 1
  case "$v" in *[!ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789._~/:-]*) return 1 ;; esac
  [[ $v =~ $re ]]
}
sc_step arguments
case "$target" in
  aws)
    smoke_url_ok "$base_url" "$SMOKE_AWS_URL_RE" \
      || sc_usage_error "--base-url for target aws must be https://<api-id>.execute-api.us-east-2.amazonaws.com (network output http_api_endpoint, no trailing slash)"
    [ -n "$environment" ] || sc_usage_error "missing --environment (target aws)"
    sc_check_environment "$environment"
    sc_is_lower_hex "$git_sha" 40 || sc_usage_error "--git-sha must be the full 40-hex deployed Git SHA (target aws)"
    ;;
  local)
    smoke_url_ok "$base_url" "$SMOKE_LOCAL_URL_RE" \
      || sc_usage_error "--base-url for target local must be http://127.0.0.1:<port> or http://localhost:<port>"
    ;;
  *) sc_usage_error "--target must be aws or local" ;;
esac
[[ $key_env =~ $SMOKE_KEY_ENV_RE ]] || sc_usage_error "--api-key-env must be an environment variable name"
sc_is_int "$total_s" && [ "$total_s" -ge 10 ] && [ "$total_s" -le 600 ] || sc_usage_error "--total-timeout-seconds must be 10..600"
sc_is_int "$request_s" && [ "$request_s" -ge 1 ] && [ "$request_s" -le 60 ] || sc_usage_error "--request-timeout-seconds must be 1..60"
[ "${#question}" -ge 1 ] && [ "${#question}" -le 1000 ] || sc_usage_error "--question must be 1..1000 characters"
# The key is expanded only below this line: here, in sc_register_secret and sc_redact, and in the
# `printf 'Authorization: Bearer %s'` of request(), which writes it to curl's standard input. None
# of these may run with tracing on; the check refuses if anything switched tracing back on.
case "$-" in *x*) { set +x; } 2> /dev/null; sc_fail 2 "REFUSED: shell tracing is on; smoke-test.sh never traces while it holds the API key" ;; esac
api_key="${!key_env-}"
if [ -z "$api_key" ] && [ "$SC_DRY_RUN" -eq 0 ]; then
  sc_fail 4 "the environment variable $key_env (API key with scopes query and read) is not set"
fi
sc_register_secret "$api_key"
deadline=$(($(date +%s) + total_s))
sc_ok "target=$target base-url=$base_url key-from=\$$key_env (never printed)"

sc_step tools
if [ "$SC_DRY_RUN" -eq 1 ]; then sc_skip "dry run (would require curl and jq, and aws for target aws)"; else
  sc_require_tools curl jq
  if [ "$target" = "aws" ]; then sc_require_tools aws; fi
  sc_ok
fi

# request <name> <method> <path> <auth:yes|no> [body file] [idempotency key]
# Sets HTTP_STATUS, HTTP_TRACE and writes the body to $SC_TMP/<name>.body.
HTTP_STATUS="" HTTP_TRACE=""
request() {
  local name="$1" method="$2" path="$3" auth="$4" body="${5:-}" idem="${6:-}"
  local remaining=$((deadline - $(date +%s)))
  [ "$remaining" -gt 0 ] || sc_fail 6 "total time bound of $total_s s reached before $method $path"
  local max_t="$request_s"
  if [ "$remaining" -lt "$max_t" ]; then max_t="$remaining"; fi
  local args=(-sS -X "$method" -o "$SC_TMP/$name.body" -D "$SC_TMP/$name.headers" -w '%{http_code}'
    --max-time "$max_t" -H 'Accept: application/json')
  if [ -n "$body" ]; then args+=(-H 'Content-Type: application/json' --data-binary "@$body"); fi
  if [ -n "$idem" ]; then args+=(-H "Idempotency-Key: $idem"); fi
  if [ "$auth" = "yes" ]; then args+=(-H @-); fi
  if [ "$SC_DRY_RUN" -eq 1 ]; then
    sc_show 'DRY-RUN:' curl "${args[@]}" "$base_url$path"
    if [ "$auth" = "yes" ]; then echo "         (standard input: 'Authorization: Bearer <value of \$$key_env, never printed>')"; fi
    HTTP_STATUS="dry-run" HTTP_TRACE="run1:<dry-run-trace>"
    return 0
  fi
  sc_show 'RUN:' curl "${args[@]}" "$base_url$path"
  local rc=0
  if [ "$auth" = "yes" ]; then
    HTTP_STATUS=$(printf 'Authorization: Bearer %s\n' "$api_key" | curl "${args[@]}" "$base_url$path" 2> "$SC_TMP/$name.err") || rc=$?
  else
    HTTP_STATUS=$(curl "${args[@]}" "$base_url$path" 2> "$SC_TMP/$name.err" < /dev/null) || rc=$?
  fi
  if [ "$rc" -ne 0 ]; then
    sc_redact < "$SC_TMP/$name.err"
    if [ "$rc" -eq 28 ]; then sc_fail 6 "$method $path timed out after $max_t s"; fi
    sc_fail 1 "curl exited $rc for $method $path"
  fi
  HTTP_TRACE=$(tr -d '\r' < "$SC_TMP/$name.headers" | sed -n 's/^[Xx]-[Tt]race-[Ii]d:[[:space:]]*//p' | tail -n 1)
  printf 'HTTP %s %s -> %s trace=%s\n' "$method" "$path" "$HTTP_STATUS" "${HTTP_TRACE:-<none>}" | sc_redact
}
# expect <name> <status...>: the status is one of the expected ones and the trace ID is present.
expect() {
  local name="$1"
  shift
  [ "$SC_DRY_RUN" -eq 1 ] && return 0
  local s ok=0
  for s in "$@"; do if [ "$HTTP_STATUS" = "$s" ]; then ok=1; fi; done
  if [ "$ok" -eq 0 ]; then
    echo "response body (first 2000 bytes, redacted):"
    head -c 2000 "$SC_TMP/$name.body" | sc_redact
    echo
    sc_fail 1 "$name: status $HTTP_STATUS, expected $*"
  fi
}
expect_trace() {
  [ "$SC_DRY_RUN" -eq 1 ] && return 0
  printf '%s' "$HTTP_TRACE" | grep -Eq "$TRACE_RE" || sc_fail 1 "$1: missing or malformed X-Trace-Id '$HTTP_TRACE'"
}
json_field() {
  # json_field <name> <jq filter>: prints the value or "" (dry run: a placeholder).
  if [ "$SC_DRY_RUN" -eq 1 ]; then printf '<%s:%s>' "$1" "${2##*.}"; return 0; fi
  jq -r "$2 // empty" "$SC_TMP/$1.body" 2> /dev/null || true
}
# header_value <name> <header>: the last value of a response header (case-insensitive), or "".
header_value() {
  [ "$SC_DRY_RUN" -eq 1 ] && return 0
  tr -d '\r' < "$SC_TMP/$1.headers" | awk -v h="$2" 'BEGIN { h = tolower(h) ":" } tolower(substr($0, 1, length(h))) == h { v = substr($0, length(h) + 1); sub(/^[[:space:]]+/, "", v); last = v } END { print last }'
}

# --- ops-endpoints ----------------------------------------------------------------------------
sc_step ops-endpoints
if [ "$target" = "aws" ]; then
  for p in /healthz /readyz /metrics; do
    n="ops${p//\//-}"
    request "$n" GET "$p" no
    expect "$n" 404
  done
  sc_ok "/healthz /readyz /metrics are not routed publicly (404)"
else
  request healthz GET /healthz no
  expect healthz 200
  expect_trace healthz
  [ "$SC_DRY_RUN" -eq 1 ] || [ "$(json_field healthz .status)" = "ok" ] || sc_fail 1 "/healthz body is not {\"status\":\"ok\"}"
  request readyz GET /readyz no
  expect readyz 200
  expect_trace readyz
  [ "$SC_DRY_RUN" -eq 1 ] || [ "$(json_field readyz .status)" = "ready" ] || sc_fail 1 "/readyz body is not {\"status\":\"ready\"}"
  request metrics GET /metrics no
  expect metrics 401
  sc_ok "healthz ok, readyz ready, metrics needs a key"
fi

# --- auth-required ----------------------------------------------------------------------------
sc_step auth-required
if command -v jq > /dev/null 2>&1; then
  jq -n --arg q "$question" '{question: $q, mode: "synchronous"}' > "$SC_TMP/query.json"
  jq -n --arg q "$question (idempotency conflict check)" '{question: $q, mode: "synchronous"}' > "$SC_TMP/query-conflict.json"
elif [ "$SC_DRY_RUN" -eq 1 ]; then
  printf '{"question":"<--question>","mode":"synchronous"}\n' > "$SC_TMP/query.json"
  printf '{"question":"<--question> (idempotency conflict check)","mode":"synchronous"}\n' > "$SC_TMP/query-conflict.json"
else
  sc_fail 4 "jq is required to encode the question"
fi
request noauth POST /v1/query no "$SC_TMP/query.json"
expect noauth 401
expect_trace noauth
sc_ok

# --- query ------------------------------------------------------------------------------------
sc_step query "authenticated POST /v1/query with an Idempotency-Key"
# Not a secret: a fresh key per run, so the replay check below never meets an older record.
idem_key="smoke-$(sc_stamp)-$(od -An -N8 -tx1 /dev/urandom | tr -d ' \n')"
request query POST /v1/query yes "$SC_TMP/query.json" "$idem_key"
expect query 200 202
expect_trace query
query_trace="$HTTP_TRACE"
query_status="$HTTP_STATUS"
query_id=$(json_field query .queryId)
first_job_id=$(json_field query .jobId)
if [ "$HTTP_STATUS" = "202" ]; then
  job_id=$(json_field query .jobId)
  printf '%s' "$job_id" | grep -Eq '^run1:[0-9a-f-]{36}$' || sc_fail 1 "202 without a run1: jobId"
  while :; do
    request job GET "/v1/jobs/$job_id" yes
    expect job 200
    expect_trace job
    state=$(json_field job .state)
    sc_info "job $job_id state $state"
    case "$state" in
      SUCCEEDED) break ;;
      FAILED) sc_fail 1 "job $job_id FAILED: $(json_field job .error.code)" ;;
    esac
    [ "$(date +%s)" -lt "$deadline" ] || sc_fail 6 "job $job_id not finished within $total_s s"
    sleep 3
  done
  request result GET "/v1/jobs/$job_id/result" yes
  expect result 200
  expect_trace result
fi
[ "$SC_DRY_RUN" -eq 1 ] || printf '%s' "$query_id" | grep -Eq '^qp1:[0-9a-f]{64}$' || sc_fail 1 "no qp1: queryId in the query response"
sc_ok "queryId=$query_id trace=$query_trace idempotency-key=$idem_key"

# --- idempotency ------------------------------------------------------------------------------
sc_step idempotency "same key and body = replay; same key, other body = 409 IDEMPOTENCY_CONFLICT"
while :; do
  request replay POST /v1/query yes "$SC_TMP/query.json" "$idem_key"
  if [ "$SC_DRY_RUN" -eq 0 ] && [ "$HTTP_STATUS" = "409" ] && [ "$(json_field replay .error)" = "IDEMPOTENCY_IN_PROGRESS" ]; then
    [ "$(date +%s)" -lt "$deadline" ] || sc_fail 6 "replay still IDEMPOTENCY_IN_PROGRESS at the $total_s s bound"
    sc_info "replay: IDEMPOTENCY_IN_PROGRESS (retryable); retrying in 3 s"
    sleep 3
    continue
  fi
  break
done
expect replay "$query_status"
expect_trace replay
if [ "$SC_DRY_RUN" -eq 0 ]; then
  [ "$(header_value replay Idempotent-Replayed)" = "true" ] || sc_fail 1 "replay: no 'Idempotent-Replayed: true' header (OpenAPI IdempotencyKey)"
  if [ "$query_status" = "200" ]; then
    [ "$(json_field replay .queryId)" = "$query_id" ] || sc_fail 1 "replay: queryId $(json_field replay .queryId) differs from $query_id"
  else
    [ "$(json_field replay .jobId)" = "$first_job_id" ] || sc_fail 1 "replay: jobId $(json_field replay .jobId) differs from $first_job_id"
  fi
fi
request conflict POST /v1/query yes "$SC_TMP/query-conflict.json" "$idem_key"
expect conflict 409
expect_trace conflict
if [ "$SC_DRY_RUN" -eq 0 ]; then
  [ "$(json_field conflict .error)" = "IDEMPOTENCY_CONFLICT" ] || sc_fail 1 "conflict: error '$(json_field conflict .error)', expected IDEMPOTENCY_CONFLICT"
  [ "$(jq -r '.retryable' "$SC_TMP/conflict.body" 2> /dev/null)" = "false" ] || sc_fail 1 "conflict: retryable is not false"
fi
sc_ok "replay status=$query_status Idempotent-Replayed=true same id; conflict 409 IDEMPOTENCY_CONFLICT"

# --- evidence ---------------------------------------------------------------------------------
sc_step evidence "evidence lookup"
request qevidence GET "/v1/queries/$query_id/evidence" yes
expect qevidence 200
expect_trace qevidence
[ "$SC_DRY_RUN" -eq 1 ] || [ "$(json_field qevidence .queryId)" = "$query_id" ] || sc_fail 1 "evidence page names another queryId"
evidence_id=$(json_field qevidence '.evidence[0].evidenceId')
if [ -z "$evidence_id" ]; then
  if [ "$allow_no_evidence" -eq 1 ]; then
    sc_skip "the query has no evidence item (--allow-no-evidence)"
  else
    sc_fail 1 "the query has no evidence item; choose a --question that the loaded graph answers, or pass --allow-no-evidence"
  fi
else
  request evidence GET "/v1/evidence/$evidence_id" yes
  expect evidence 200
  expect_trace evidence
  [ "$SC_DRY_RUN" -eq 1 ] || [ "$(json_field evidence .evidenceId)" = "$evidence_id" ] || sc_fail 1 "GET /v1/evidence returned another evidenceId"
  sc_ok "evidenceId=$evidence_id"
fi

# --- revision ---------------------------------------------------------------------------------
sc_step revision "deployed image tag = --git-sha (read-only AWS)"
if [ "$target" = "local" ]; then
  sc_skip "target local has no deployed revision"
else
  cluster=$(sc_cluster_name "$environment")
  for role in "${SC_ROLES[@]}"; do
    sname=$(sc_service_name "$environment" "$role")
    sc_capture row "arn:aws:ecs:$SC_REGION:<account>:task-definition/$sname:1"$'\t'"1" \
      aws ecs describe-services --region "$SC_REGION" --cluster "$cluster" --services "$sname" \
      --query 'services[0].[taskDefinition, runningCount]' --output text
    IFS=$'\t' read -r td running <<< "$row"
    sc_capture image "<repository>:$git_sha" aws ecs describe-task-definition --region "$SC_REGION" --task-definition "$td" \
      --query "taskDefinition.containerDefinitions[?name=='$SC_CONTAINER_NAME'] | [0].image" --output text
    [ "${image##*:}" = "$git_sha" ] || sc_fail 1 "$sname runs image tag ${image##*:}, expected $git_sha"
    case "$role" in
      query-api | jobs-api | evidence-api)
        sc_is_int "$running" && [ "$running" -ge 1 ] || sc_fail 1 "$sname has no running task (running=$running)"
        ;;
    esac
    echo "REVISION $role task-definition=$td image-tag=${image##*:} running=$running" | sc_redact
  done
  sc_ok
fi

if [ "$SC_DRY_RUN" -eq 1 ]; then sc_result_ok "dry-run (no request sent)"; else sc_result_ok "target=$target queryId=$query_id"; fi
