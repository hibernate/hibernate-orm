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
interval_seconds=10
timeout_seconds="${WAIT_TIMEOUT_SECONDS:-3600}"

artifacts_url="repos/${GITHUB_REPOSITORY}/actions/runs/${GITHUB_RUN_ID}/artifacts?name=${artifact_name}"
jobs_url="repos/${GITHUB_REPOSITORY}/actions/runs/${GITHUB_RUN_ID}/attempts/${GITHUB_RUN_ATTEMPT}/jobs?per_page=100"

start=$SECONDS
while true; do
  available=$(gh api "$artifacts_url" --jq '[.artifacts[] | select(.expired | not)] | length')
  if [[ "$available" != "0" ]]; then
    echo "Artifact '${artifact_name}' is available after $(( SECONDS - start ))s"
    exit 0
  fi

  # Fail fast if the initial build finished without uploading the artifact (failed or cancelled)
  conclusion=$(gh api --paginate "$jobs_url" \
    --jq ".jobs[] | select(.name | endswith(\"${job_name_suffix}\")) | .conclusion // empty" | head -n 1)
  if [[ -n "$conclusion" ]]; then
    # The job may have completed just after the artifact check
    available=$(gh api "$artifacts_url" --jq '[.artifacts[] | select(.expired | not)] | length')
    if [[ "$available" != "0" ]]; then
      exit 0
    fi
    echo "::error::The ${job_name_suffix} job finished (${conclusion}) without uploading '${artifact_name}'"
    exit 1
  fi

  if (( SECONDS - start > timeout_seconds )); then
    echo "::error::Timed out after ${timeout_seconds}s waiting for '${artifact_name}'"
    exit 1
  fi
  sleep "$interval_seconds"
done
