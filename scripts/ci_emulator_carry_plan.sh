#!/usr/bin/env bash
# U6 / U6b (#991, #2166): the emulator-carry job of build-apk.yml.
#
# Picks an earlier full run of this workflow on the same branch and plans a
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
#   CARRY_CANDIDATES  how many earlier runs to try when picking (default 5)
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

# Prints nothing and returns 0 when run $1 can be carried from (outputs written),
# else returns 1 with the reason appended to reasons[].
try_run() {
  local id="$1" dir="carry-plan/run-$1" field path repo head_repo branch status event prior_head
  mkdir -p "$dir"
  if ! gh api "repos/$GITHUB_REPOSITORY/actions/runs/$id" > "$dir/run.json" 2> "$dir/run.err"; then
    reasons+=("run $id unreadable: $(cat "$dir/run.err")"); return 1
  fi
  field() { jq -r "$1 // \"(none)\"" "$dir/run.json"; }
  path="$(field .path)"; repo="$(field .repository.full_name)"; head_repo="$(field .head_repository.full_name)"
  branch="$(field .head_branch)"; status="$(field .status)"; event="$(field .event)"; prior_head="$(field .head_sha)"
  echo "Earlier run $id: path=$path repo=$repo head_repo=$head_repo branch=$branch status=$status event=$event head=$prior_head"
  [[ "$path" == ".github/workflows/build-apk.yml" ]] || { reasons+=("run $id is workflow $path"); return 1; }
  [[ "$repo" == "$GITHUB_REPOSITORY" && "$head_repo" == "$GITHUB_REPOSITORY" ]] || { reasons+=("run $id is from $head_repo into $repo"); return 1; }
  [[ "$branch" == "$BRANCH" ]] || { reasons+=("run $id ran on branch $branch, this run on $BRANCH"); return 1; }
  [[ "$status" == "completed" ]] || { reasons+=("run $id is $status"); return 1; }
  [[ "$prior_head" != "$HEAD_SHA" ]] || { reasons+=("run $id tested this same head"); return 1; }
  # Cheap path check first: a head that changed app code is refused before any download.
  python3 "$planner" classify "$prior_head" "$HEAD_SHA" > "$dir/classify.out" 2> "$dir/classify.err"
  if [[ "$(sed -n 's/^carry=//p' "$dir/classify.out")" != "true" ]]; then
    reasons+=("run $id: $(head -1 "$dir/classify.err")"); return 1
  fi
  if ! gh run download "$id" -R "$GITHUB_REPOSITORY" -p 'ATLAS-android-UI-evidence-shard-[0-9]' -D "$dir/prior" > "$dir/download.log" 2>&1; then
    reasons+=("shard artifacts of run $id not downloadable: $(tr '\n' ' ' < "$dir/download.log")"); return 1
  fi
  local index api_file prior_api
  for index in 0 1 2 3; do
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
    reasons+=("run $id: $(sed -n 's/^reason=//p' "$dir/plan.out")"); return 1
  fi
  { echo "carry=true"; echo "prior_run=$id"; echo "prior_head=$prior_head"; } >> "$out"
  echo "ATLAS_CARRY from run $id head $prior_head: $(sed -n 's/^reason=//p' "$dir/plan.out")" | tee carry-plan/decision.txt
  return 0
}

[[ "${FULL_SUITE:-false}" != "true" ]] || refuse "label emulator:full-suite is set"
case "${REQUESTED:-}" in
  off) refuse "carry_from_run=off" ;;
  '')
    if ! gh api "repos/$GITHUB_REPOSITORY/actions/workflows/build-apk.yml/runs?branch=$BRANCH&status=completed&per_page=30" > carry-plan/runs.json 2> carry-plan/runs.err; then
      refuse "earlier runs of branch $BRANCH unreadable: $(cat carry-plan/runs.err)"
    fi
    mapfile -t candidates < <(jq -r --arg head "$HEAD_SHA" '.workflow_runs[] | select(.head_sha != $head) | .id' carry-plan/runs.json | head -n "${CARRY_CANDIDATES:-5}")
    [[ "${#candidates[@]}" -gt 0 ]] || refuse "no earlier completed run on branch $BRANCH"
    echo "Candidate earlier runs, newest first: ${candidates[*]}"
    ;;
  *)
    [[ "$REQUESTED" =~ ^[0-9]+$ ]] || refuse "carry_from_run is not a run id or off: '$REQUESTED'"
    candidates=("$REQUESTED")
    ;;
esac
for id in "${candidates[@]}"; do
  try_run "$id" && exit 0
  echo "ATLAS_CARRY not from run $id: ${reasons[-1]}"
done
refuse "$(IFS='|'; echo "${reasons[*]}" | sed 's/|/; /g')"
