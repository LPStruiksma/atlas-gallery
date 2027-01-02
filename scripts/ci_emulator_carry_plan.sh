#!/usr/bin/env bash
# U6 / U6b (#991, #2166): the emulator-carry job of build-apk.yml.
#
# Picks an earlier full run of this workflow in this repository and plans a
# carry-forward against it with ci_emulator_carry_forward.py. Never fails the
# workflow: every refusal writes carry=false with its reason and the four full
# shards run. Writes carry, prior_run and prior_head to $GITHUB_OUTPUT and the
# decision, the API responses and the plan to carry-plan/.
#
# Environment:
#   REQUESTED   carry_from_run input: '' picks the run itself, 'off' disables,
#               a run id uses exactly that run
#   FULL_SUITE  'true' when the PR carries the emulator:full-suite label
#   BRANCH      the run's branch (PR head ref on pull_request)
#   HEAD_SHA    the commit under test (PR head on pull_request)
#   API_LEVEL   emulator API level of this run
#   GITHUB_REPOSITORY, GITHUB_OUTPUT  as Actions sets them
#   CARRY_CANDIDATES  how many earlier runs to try per search (default 5)
set -uo pipefail

out="${GITHUB_OUTPUT:?}"
planner="$(dirname "$0")/ci_emulator_carry_forward.py"
mkdir -p carry-plan
reasons=()

refuse() {
  echo "carry=false" >> "$out"
  echo "ATLAS_CARRY full suite: $*" | tee carry-plan/decision.txt
  echo "::notice::Carry-forward not used, the full suite runs: $*"
  exit 0
}

# Keep both streams and the exit code even if a later candidate succeeds.
record_git() {
  local log="$1" rc
  shift
  git "$@" >> "$log" 2>&1
  rc=$?
  echo "git $* exited $rc" >> "$log"
  return "$rc"
}

# Returns 0 when run $1 can be carried from (outputs written),
# else returns 1 with the reason appended to reasons[].
try_run() {
  local id="$1" dir="carry-plan/run-$1" path repo head_repo branch status event prior_head
  mkdir -p "$dir"
  if ! gh api "repos/$GITHUB_REPOSITORY/actions/runs/$id" > "$dir/run.json" 2> "$dir/run.err"; then
    reasons+=("run $id unreadable: $(cat "$dir/run.err")"); return 1
  fi
  if ! python3 -c '
import json, sys
run = json.load(sys.stdin)
for value in (run.get("path"), (run.get("repository") or {}).get("full_name"),
              (run.get("head_repository") or {}).get("full_name"), run.get("head_branch"),
              run.get("status"), run.get("event"), run.get("head_sha")):
    print(value or "(none)")
' < "$dir/run.json" > "$dir/fields" 2>> "$dir/run.err"; then
    reasons+=("run $id invalid: $(cat "$dir/run.err")"); return 1
  fi
  {
    read -r path; read -r repo; read -r head_repo; read -r branch
    read -r status; read -r event; read -r prior_head
  } < "$dir/fields"
  echo "Earlier run $id: path=$path repo=$repo head_repo=$head_repo branch=$branch status=$status event=$event head=$prior_head"
  [[ "$path" == ".github/workflows/build-apk.yml" ]] || { reasons+=("run $id is workflow $path"); return 1; }
  [[ "$repo" == "$GITHUB_REPOSITORY" && "$head_repo" == "$GITHUB_REPOSITORY" ]] || { reasons+=("run $id is from $head_repo into $repo"); return 1; }
  [[ "$status" == "completed" ]] || { reasons+=("run $id is $status"); return 1; }
  [[ "$prior_head" =~ ^[0-9a-f]{40}$ ]] || { reasons+=("run $id invalid head $prior_head"); return 1; }
  if ! record_git "$dir/git.log" cat-file -e "$prior_head^{commit}"; then
    # checkout leaves no credentials. Use the job's GH_TOKEN only for this fetch.
    if ! record_git "$dir/git.log" -c credential.helper= -c 'credential.https://github.com.helper=!gh auth git-credential' \
        fetch --no-tags --no-recurse-submodules origin "$prior_head" ||
       ! record_git "$dir/git.log" cat-file -e "$prior_head^{commit}"; then
      reasons+=("run $id head unavailable: $(cat "$dir/git.log")"); return 1
    fi
  fi
  # Cheap path check first: a head that changed app code is refused before any download.
  if ! python3 "$planner" classify "$prior_head" "$HEAD_SHA" > "$dir/classify.out" 2> "$dir/classify.err" ||
     [[ "$(sed -n 's/^carry=//p' "$dir/classify.out")" != "true" ]]; then
    reasons+=("run $id: $(cat "$dir/classify.err")"); return 1
  fi
  if ! python3 "${planner%/*}/ci_latest_artifacts.py" "$id" 'ATLAS-android-UI-evidence-shard-[0-9]' "$dir/prior" > "$dir/download.log" 2>&1; then
    reasons+=("shard artifacts of run $id not downloadable: $(tr '\n' ' ' < "$dir/download.log")"); return 1
  fi
  local index api_file prior_api parts
  parts="$(sed -n 's/^SHARD_COUNT = //p' "${planner%/*}/ci_suite_partition.py")"
  for ((index = 0; index < parts; index++)); do
    api_file="$dir/prior/ATLAS-android-UI-evidence-shard-$index/ui-evidence/emulator-api.txt"
    prior_api=35
    if [[ -f "$api_file" ]]; then prior_api="$(tr -d '[:space:]' < "$api_file")"
    elif [[ "$event" != "pull_request" ]]; then reasons+=("run $id shard $index records no emulator API level"); return 1; fi
    [[ "$prior_api" == "$API_LEVEL" ]] || { reasons+=("run $id shard $index ran API $prior_api, this run API $API_LEVEL"); return 1; }
  done
  if ! python3 "$planner" plan "$prior_head" "$HEAD_SHA" "$dir/prior" carry-plan > "$dir/plan.out" 2>&1; then
    reasons+=("run $id planner failed: $(tr '\n' ' ' < "$dir/plan.out")"); return 1
  fi
  cat "$dir/plan.out"
  if [[ "$(sed -n 's/^carry=//p' "$dir/plan.out")" != "true" ]]; then
    reasons+=("run $id: $(cat "$dir/plan.out")"); return 1
  fi
  { echo "carry=true"; echo "prior_run=$id"; echo "prior_head=$prior_head"; } >> "$out"
  echo "ATLAS_CARRY from run $id head $prior_head: $(sed -n 's/^reason=//p' "$dir/plan.out")" | tee carry-plan/decision.txt
  return 0
}

declare -A seen=()
search_runs() {
  local scope="$1" query="$2" file="carry-plan/$1" id count=0
  local -a candidates
  if ! gh api "repos/$GITHUB_REPOSITORY/actions/workflows/build-apk.yml/runs?${query}status=completed&per_page=30" > "$file.json" 2> "$file.err" ||
     ! python3 -c '
import json, sys
for run in json.load(sys.stdin)["workflow_runs"]:
    if sys.argv[2] == "runs" or run.get("head_branch") != sys.argv[1]:
        print(int(run["id"]))
' "$BRANCH" "$scope" < "$file.json" > "$file.ids" 2>> "$file.err"; then
    reasons+=("$scope unreadable: $(cat "$file.err")")
    echo "ATLAS_CARRY ${reasons[-1]}"
    return
  fi
  mapfile -t candidates < "$file.ids"
  for id in "${candidates[@]}"; do
    [[ -z "${seen[$id]:-}" ]] || continue
    seen[$id]=1
    try_run "$id" && exit 0
    echo "ATLAS_CARRY not from run $id: ${reasons[-1]}" | tee "carry-plan/run-$id/refusal.txt"
    (( ++count >= ${CARRY_CANDIDATES:-5} )) && break
  done
}

[[ "${FULL_SUITE:-false}" != "true" ]] || refuse "label emulator:full-suite is set"
case "${REQUESTED:-}" in
  off) refuse "carry_from_run=off" ;;
  '')
    branch_query="$(python3 -c 'import sys, urllib.parse; print(urllib.parse.quote(sys.argv[1], safe=""))' "$BRANCH")"
    search_runs runs "branch=$branch_query&"
    search_runs other-runs ""
    (( ${#reasons[@]} )) || refuse "no earlier completed run on branch $BRANCH or other branches"
    ;;
  *)
    [[ "$REQUESTED" =~ ^[0-9]+$ ]] || refuse "carry_from_run is not a run id or off: '$REQUESTED'"
    try_run "$REQUESTED" && exit 0
    ;;
esac
refuse "$(printf '%s\n' "${reasons[@]}")"
