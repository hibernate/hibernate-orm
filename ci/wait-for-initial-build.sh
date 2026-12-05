#! /bin/bash

# Waits until the "Initial build" job of the current workflow run has uploaded the build cache artifact.
#
# Test jobs don't declare `needs` on the initial build, so that they get a runner, set up JDKs
# and start their database while the initial build compiles; they only wait here before
# downloading the build cache.
#
# Requires GH_TOKEN with `actions: read`, GITHUB_REPOSITORY, GITHUB_RUN_ID and GITHUB_RUN_ATTEMPT.

set -euo pipefail

artifact_name="${ARTIFACT_NAME:-gradle-build-cache}"
job_name_suffix="Initial build"
interval_seconds=30
timeout_seconds="${WAIT_TIMEOUT_SECONDS:-3600}"

artifacts_url="repos/${GITHUB_REPOSITORY}/actions/runs/${GITHUB_RUN_ID}/artifacts?name=${artifact_name}"
jobs_url="repos/${GITHUB_REPOSITORY}/actions/runs/${GITHUB_RUN_ID}/attempts/${GITHUB_RUN_ATTEMPT}/jobs?per_page=100"

api_error_file=$(mktemp)
trap 'rm -f "$api_error_file"' EXIT

github_api() {
  local output status attempt delay=5 remaining
  for attempt in 1 2 3; do
    if (( SECONDS - start >= timeout_seconds )); then
      echo "::error::Timed out after ${timeout_seconds}s waiting for '${artifact_name}'" >&2
      return 1
    fi
    if output=$(gh api "$@" 2>"$api_error_file"); then
      cat "$api_error_file" >&2
      printf '%s\n' "$output"
      return 0
    else
      status=$?
      cat "$api_error_file" >&2
    fi
    # Retry server failures, leaving permission and rate-limit errors to the caller.
    if (( attempt == 3 )) || ! [[ $(<"$api_error_file") =~ \(HTTP\ 5[0-9][0-9]\) ]]; then
      return "$status"
    fi
    remaining=$(( timeout_seconds - (SECONDS - start) ))
    if (( remaining > 0 )); then
      if (( delay > remaining )); then
        delay=$remaining
      fi
      echo "::warning::GitHub API request failed (attempt ${attempt}/3); retrying in ${delay}s" >&2
      sleep "$delay"
      delay=$(( delay * 2 ))
    fi
  done
}

start=$SECONDS
while true; do
  available=$(github_api "$artifacts_url" --jq '[.artifacts[] | select(.expired | not)] | length')
  if [[ "$available" != "0" ]]; then
    echo "Artifact '${artifact_name}' is available after $(( SECONDS - start ))s"
    exit 0
  fi

  # Fail fast if the initial build finished without uploading the artifact (failed or cancelled)
  conclusion=$(github_api --paginate "$jobs_url" \
    --jq ".jobs[] | select(.name | endswith(\"${job_name_suffix}\")) | .conclusion // empty" | head -n 1)
  if [[ -n "$conclusion" ]]; then
    # The job may have completed just after the artifact check
    available=$(github_api "$artifacts_url" --jq '[.artifacts[] | select(.expired | not)] | length')
    if [[ "$available" != "0" ]]; then
      exit 0
    fi
    echo "::error::The ${job_name_suffix} job finished (${conclusion}) without uploading '${artifact_name}'"
    exit 1
  fi

  remaining=$(( timeout_seconds - (SECONDS - start) ))
  if (( remaining <= 0 )); then
    echo "::error::Timed out after ${timeout_seconds}s waiting for '${artifact_name}'"
    exit 1
  fi
  sleep "$(( remaining < interval_seconds ? remaining : interval_seconds ))"
done
