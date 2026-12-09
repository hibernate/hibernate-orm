#! /bin/bash

DIR="$( cd "$( dirname "${BASH_SOURCE[0]}" )" >/dev/null 2>&1 && pwd )"

java -version

if [ "$RDBMS" == "sybase" ]; then
  report_sybase_locks() {
    local build_status=$?
    local container_cli
    echo "Reporting Sybase lock configuration and peak usage"
    if command -v docker > /dev/null; then
      container_cli=$(command -v docker)
    elif command -v podman > /dev/null; then
      container_cli=$(command -v podman)
    else
      echo "WARNING: Cannot report Sybase lock usage: neither docker nor podman found"
      exit "$build_status"
    fi

    "$container_cli" exec -i sybase bash -c "source /opt/sybase/SYBASE.sh; /opt/sybase/OCS-16_0/bin/isql -Usa -P myPassword -S MYSYBASE -w 220" <<'EOSQL' || echo "WARNING: Could not report Sybase lock usage"
sp_configure 'number of locks'
go
sp_monitorconfig 'number of locks'
go
EOSQL
    exit "$build_status"
  }

  trap report_sybase_locks EXIT
  bash "$DIR/build.sh" "$@"
else
  exec bash "$DIR/build.sh" "$@"
fi
