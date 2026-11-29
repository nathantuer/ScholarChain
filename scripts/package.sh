#!/usr/bin/env bash
# package.sh: build the batch job jars and the services image of ONE clean commit, tagged and
# checksummed by its Git SHA, and write a package manifest (ScholarChain, Phase 13, work order
# I13-2; README Phase 13 item 2; decision H13-5). It NEVER pushes: the ECR push stays in
# deploy.sh behind a recorded deployment approval. No AWS call, no Terraform.
#
# Usage:
#   scripts/package.sh [--evidence-dir <new folder>] [--jobs-only]
#                      [--build-timeout-seconds 3600] [--dry-run]
#   scripts/package.sh --help
#
# Prerequisites: bash 4+, git, a JDK 17+, sbt, unzip (to read jar manifests), shasum or
# sha256sum; Docker (CLI and a running daemon, BuildKit for `COPY --chmod`) unless --jobs-only.
# Without Docker the script refuses with exit 4 and the installation pointer below; nothing is
# installed by this script (H13-5).
#
# Steps (markers `STEP <name> BEGIN|OK|SKIP|FAIL`):
#   arguments     --evidence-dir must not exist (default
#                 <repository>/target/package-evidence/<git sha>-<UTC stamp>, gitignored build
#                 output); a versioned folder per run, never overwritten.
#   source-tree   refuses (exit 3) a dirty tree (`git status --porcelain`); the SHA is HEAD.
#   tools         git sbt java unzip; docker and `docker info` (daemon reachable) unless
#                 --jobs-only. Missing Docker: exit 4 with "install Docker Desktop (or another
#                 Docker engine with BuildKit), start it, check `docker info`, then rerun".
#   jobs          sbt -batch packageJobs (hadoop, entity-resolution and spark assemblies;
#                 B13-2). Each jar is found as modules/<module>/target/scala-*/
#                 scholarchain-<name>-*.jar (exactly one), with its SHA-256, size and
#                 Main-Class from META-INF/MANIFEST.MF. The entity-resolution jar has no
#                 Main-Class (B13-2): an EMR or local step must name the class, for example
#                 scholarchain.er.ResolveRun.
#   image         SCHOLARCHAIN_IMAGE_TAG=<git sha> sbt -batch dockerLocal (B13-2: the tag
#                 must be the 40-hex SHA; the image is scholarchain-services:<git sha>, built
#                 from the services assembly with the deployed configuration at
#                 /app/config/application.conf). Then docker image inspect: image ID,
#                 architecture, size. A local image has no registry digest; deploy.sh records
#                 the ECR digest at push (IMAGE-DIGEST). --jobs-only skips it.
#   tree-after    the tree is still clean after the builds (exit 3 otherwise).
#   manifest      <evidence dir>/package-manifest.txt (commit SHA, UTC time, tool versions,
#                 one line per artifact: path, SHA-256, size, Main-Class; image tag, ID,
#                 architecture) and <evidence dir>/SHA256SUMS (shasum -c format). No account ID,
#                 no secret: the content is local build facts only.
#
# Timeouts: each sbt build is bounded by --build-timeout-seconds (default 3600) with the
# portable watchdog sc_with_timeout (`timeout` is not assumed).
#
# --dry-run checks the arguments and the tree (a dirty tree is reported, the commands are still
# printed) and runs no sbt and no Docker command; it writes nothing.
#
# Exit status: 0 packaged; 1 a build or check failed; 2 usage error; 3 refused (dirty tree);
# 4 a prerequisite is missing (Docker, sbt, ...); 6 a build exceeded its time bound.
#
# end of help

set -Eeuo pipefail
# shellcheck source=lib/common.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd -P)/lib/common.sh"

# module folder | assembly name prefix
readonly JOB_JARS=("hadoop|scholarchain-hadoop" "entity-resolution|scholarchain-entity-resolution" "spark|scholarchain-spark")
readonly SERVICES_JAR="services|scholarchain-services"
readonly DOCKER_HELP="install Docker Desktop (https://docs.docker.com/desktop/) or another Docker engine with BuildKit, start it, confirm that 'docker info' succeeds, then rerun scripts/package.sh (decision H13-5: the human installs it; this script installs nothing)"

evidence_dir="" jobs_only=0 build_timeout=3600
while [ "$#" -gt 0 ]; do
  case "$1" in
    --evidence-dir) sc_need_value "$@"; evidence_dir="$2"; shift 2 ;;
    --jobs-only) jobs_only=1; shift ;;
    --build-timeout-seconds) sc_need_value "$@"; build_timeout="$2"; shift 2 ;;
    --dry-run) SC_DRY_RUN=1; shift ;;
    -h | --help) sc_usage; exit 0 ;;
    *) sc_usage_error "unknown argument: $1" ;;
  esac
done

# --- arguments --------------------------------------------------------------------------------
sc_step arguments
sc_is_int "$build_timeout" && [ "$build_timeout" -ge 60 ] && [ "$build_timeout" -le 7200 ] || sc_usage_error "--build-timeout-seconds must be 60..7200"
sc_require_tools git
git_sha=$(git -C "$SC_REPO_ROOT" rev-parse HEAD)
printf '%s' "$git_sha" | grep -Eq "$SC_SHA40_RE" || sc_fail 1 "HEAD is not a 40-hex SHA: $git_sha"
stamp=$(sc_stamp)
if [ -z "$evidence_dir" ]; then evidence_dir="$SC_REPO_ROOT/target/package-evidence/$git_sha-$stamp"; fi
case "$evidence_dir" in /*) ;; *) evidence_dir="$PWD/$evidence_dir" ;; esac
[ ! -e "$evidence_dir" ] || sc_usage_error "--evidence-dir $evidence_dir exists; every package run gets a new folder"
[ -d "$(dirname "$evidence_dir")" ] || [ "$evidence_dir" = "$SC_REPO_ROOT/target/package-evidence/$git_sha-$stamp" ] \
  || sc_usage_error "--evidence-dir: the parent folder $(dirname "$evidence_dir") does not exist"
sc_ok "git-sha=$git_sha evidence-dir=$evidence_dir image=$([ "$jobs_only" -eq 1 ] && echo skipped || echo "scholarchain-services:$git_sha")"
# sbt runs from the repository root.
cd "$SC_REPO_ROOT"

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

# --- source-tree ------------------------------------------------------------------------------
sc_step source-tree "clean tree at HEAD"
porcelain=$(git -C "$SC_REPO_ROOT" status --porcelain)
if [ -n "$porcelain" ]; then
  printf '%s\n' "$porcelain" | head -n 20 | sc_redact
  local_check_failed 3 "REFUSED: the source tree is dirty ($(printf '%s\n' "$porcelain" | wc -l | tr -d ' ') entries above); package only a committed revision"
else
  sc_ok "HEAD=$git_sha, clean"
fi

# --- tools ------------------------------------------------------------------------------------
sc_step tools
if [ "$SC_DRY_RUN" -eq 1 ]; then
  for t in sbt java unzip docker; do
    if command -v "$t" > /dev/null 2>&1; then sc_info "$t found"; else sc_info "$t NOT found (a real run needs it)"; fi
  done
  if [ "$jobs_only" -eq 0 ] && ! command -v docker > /dev/null 2>&1; then
    local_check_failed 4 "PREREQUISITE: docker is not on PATH; $DOCKER_HELP"
  else
    sc_skip "dry run (docker info is not run)"
  fi
else
  sc_require_tools sbt java unzip
  if [ "$jobs_only" -eq 0 ]; then
    command -v docker > /dev/null 2>&1 || sc_fail 4 "PREREQUISITE: docker is not on PATH; $DOCKER_HELP"
    sc_show 'RUN:' docker info --format '{{.ServerVersion}}'
    docker_server=$(docker info --format '{{.ServerVersion}}' 2> "$SC_TMP/docker.err") \
      || { sc_redact < "$SC_TMP/docker.err" | head -n 10; sc_fail 4 "PREREQUISITE: the Docker daemon is not reachable; $DOCKER_HELP"; }
    sc_ok "docker server $docker_server"
  else
    sc_ok "--jobs-only (no Docker needed)"
  fi
fi

# build <log> <command...>: one sbt build under the watchdog; output streamed (redacted) and kept.
build() {
  local log="$1"
  shift
  if [ "$SC_DRY_RUN" -eq 1 ]; then sc_show 'DRY-RUN:' "$@"; return 0; fi
  sc_show 'RUN:' "$@"
  { sc_with_timeout "$build_timeout" "$@" 2>&1 && echo 0 > "$SC_TMP/build.rc" || echo "$?" > "$SC_TMP/build.rc"; } \
    | tee "$log" | sc_redact || true
  local rc
  rc=$(cat "$SC_TMP/build.rc" 2> /dev/null || echo 1)
  if [ "$rc" = "143" ] || [ "$rc" = "137" ]; then sc_fail 6 "$1 exceeded ${build_timeout}s and was stopped"; fi
  [ "$rc" = "0" ] || sc_fail "$rc" "$* exited $rc (output above)"
}
# find_jar <module folder> <name prefix>: sets FOUND_JAR to the single assembly jar,
# repository-relative (no command substitution, so a refusal ends the script).
FOUND_JAR=""
find_jar() {
  local found=() f
  for f in "$SC_REPO_ROOT/modules/$1/target/"scala-*/"$2"-*.jar; do
    if [ -f "$f" ]; then found+=("$f"); fi
  done
  [ "${#found[@]}" -eq 1 ] || sc_fail 1 "expected exactly one $2-*.jar under modules/$1/target/scala-*/ (found ${#found[@]}); remove stale builds of other versions"
  FOUND_JAR="${found[0]#"$SC_REPO_ROOT"/}"
}
main_class() {
  unzip -p "$SC_REPO_ROOT/$1" META-INF/MANIFEST.MF 2> /dev/null | tr -d '\r' | sed -n 's/^Main-Class: *//p' | head -n 1
}
artifact_lines=()
record_jar() {
  local rel="$1" sha size mc
  sha=$(sc_sha256 "$SC_REPO_ROOT/$rel")
  size=$(wc -c < "$SC_REPO_ROOT/$rel" | tr -d ' ')
  mc=$(main_class "$rel")
  artifact_lines+=("artifact path=$rel sha256=$sha bytes=$size main-class=${mc:-none}")
  printf '%s  %s\n' "$sha" "$rel" >> "$SC_TMP/SHA256SUMS"
  echo "ARTIFACT $rel sha256=$sha bytes=$size main-class=${mc:-none}"
}
: > "$SC_TMP/SHA256SUMS"

# --- jobs -------------------------------------------------------------------------------------
sc_step jobs "sbt -batch packageJobs"
build "$SC_TMP/jobs.log" sbt -batch packageJobs
if [ "$SC_DRY_RUN" -eq 1 ]; then
  for j in "${JOB_JARS[@]}"; do sc_info "would record modules/${j%%|*}/target/scala-*/${j#*|}-*.jar (SHA-256, size, Main-Class)"; done
  sc_skip "dry run"
else
  for j in "${JOB_JARS[@]}"; do
    find_jar "${j%%|*}" "${j#*|}"
    record_jar "$FOUND_JAR"
  done
  sc_ok
fi

# --- image ------------------------------------------------------------------------------------
sc_step image "scholarchain-services:$git_sha (local only; never pushed here)"
image_ref="scholarchain-services:$git_sha"
image_id="" image_arch="" image_size=""
if [ "$jobs_only" -eq 1 ]; then
  sc_skip "--jobs-only"
else
  build "$SC_TMP/image.log" env "SCHOLARCHAIN_IMAGE_TAG=$git_sha" sbt -batch dockerLocal
  if [ "$SC_DRY_RUN" -eq 1 ]; then
    sc_show 'DRY-RUN:' docker image inspect --format '{{.Id}} {{.Architecture}} {{.Size}}' "$image_ref"
    sc_skip "dry run"
  else
    built=$(grep -Eo -- '--tag scholarchain-services:[^ ]+' "$SC_TMP/image.log" | tail -n 1 | sed 's/^--tag //')
    [ "$built" = "$image_ref" ] || sc_fail 1 "dockerLocal tagged '$built', expected $image_ref"
    find_jar "${SERVICES_JAR%%|*}" "${SERVICES_JAR#*|}"
    record_jar "$FOUND_JAR"
    sc_capture inspect "" docker image inspect --format '{{.Id}} {{.Architecture}} {{.Size}}' "$image_ref"
    IFS=' ' read -r image_id image_arch image_size <<< "$inspect"
    echo "IMAGE $image_ref id=$image_id architecture=$image_arch bytes=$image_size"
    sc_ok
  fi
fi

# --- tree-after -------------------------------------------------------------------------------
sc_step tree-after "the builds left the tree clean"
if [ "$SC_DRY_RUN" -eq 1 ]; then
  sc_show 'DRY-RUN:' git -C "$SC_REPO_ROOT" status --porcelain
  sc_skip "dry run"
else
  [ -z "$(git -C "$SC_REPO_ROOT" status --porcelain)" ] || sc_fail 3 "REFUSED: the build changed the source tree; it must stay clean"
  sc_ok
fi

# --- manifest ---------------------------------------------------------------------------------
sc_step manifest "$evidence_dir"
if [ "$SC_DRY_RUN" -eq 1 ]; then
  sc_info "would write $evidence_dir/package-manifest.txt and $evidence_dir/SHA256SUMS"
  sc_skip "dry run"
else
  mkdir -p "$evidence_dir"
  {
    echo "format=scholarchain-package-manifest/v1"
    echo "commit-sha=$git_sha"
    echo "tree=clean"
    echo "built-at=$(sc_now)"
    echo "java=$(java -version 2>&1 | head -n 1)"
    echo "sbt-script=$(command -v sbt)"
    for l in "${artifact_lines[@]}"; do echo "$l"; done
    if [ "$jobs_only" -eq 1 ]; then
      echo "image=not-built (--jobs-only)"
    else
      echo "image tag=$image_ref id=$image_id architecture=$image_arch bytes=$image_size registry-digest=none-until-push (deploy.sh IMAGE-DIGEST)"
      echo "docker-server=$docker_server"
    fi
    echo "note=entity-resolution jar has no Main-Class; steps name the class (for example scholarchain.er.ResolveRun)"
  } | sc_redact > "$evidence_dir/package-manifest.txt"
  cp "$SC_TMP/SHA256SUMS" "$evidence_dir/SHA256SUMS"
  cat "$evidence_dir/package-manifest.txt"
  echo "PACKAGE-MANIFEST $evidence_dir/package-manifest.txt sha256=$(sc_sha256 "$evidence_dir/package-manifest.txt")"
  sc_ok
fi

if [ "$first_local_failure" -ne 0 ]; then
  printf 'RESULT %s FAIL exit=%s dry-run: a local check failed (FAIL lines above)\n' "$SC_SCRIPT" "$first_local_failure"
  exit "$first_local_failure"
fi
if [ "$SC_DRY_RUN" -eq 1 ]; then sc_result_ok "dry-run git-sha=$git_sha (nothing built)"; else sc_result_ok "git-sha=$git_sha image=$([ "$jobs_only" -eq 1 ] && echo not-built || echo "$image_ref")"; fi
