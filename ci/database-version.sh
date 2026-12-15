#! /bin/bash

DIR="$( cd "$( dirname "${BASH_SOURCE[0]}" )" >/dev/null 2>&1 && pwd )"

source "$DIR/db-params.sh"

###############################################################################
# Detect container cli (Docker/Podman)
# Docker has priority for historical reasons.
###############################################################################
if command -v docker > /dev/null; then
  CONTAINER_CLI=$(command -v docker)
  if [[ "$(docker version | grep Podman)" == "" ]]; then
    IS_DOCKER_RUNTIME=true
    IS_PODMAN=false
  else
    IS_DOCKER_RUNTIME=false
    IS_PODMAN=true
  fi
elif command -v podman > /dev/null; then
  CONTAINER_CLI=$(command -v podman)
  IS_DOCKER_RUNTIME=false
  IS_PODMAN=true
else
  echo "ERROR: Neither docker nor podman found on PATH"
  exit 1
fi

if [ "$containerName" != '' ]; then
  image=$($CONTAINER_CLI inspect --format='{{.Config.Image}}' "$containerName")
  # Locally built images have no RepoDigests, so fall back to the image reference
  $CONTAINER_CLI inspect --format='{{if .RepoDigests}}{{index .RepoDigests 0}}{{else}}'"$image"'{{end}}' "$image"
fi