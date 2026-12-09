#! /bin/bash

DIR="$( cd "$( dirname "${BASH_SOURCE[0]}" )" >/dev/null 2>&1 && pwd )"

source "$DIR/db-params.sh"

# CI_TASK selects what to run instead of all checks, for example:
#   ciCompile: compile all source sets only
#   ciDatabaseCheck: only the tests which use the selected database
logAndExec ./gradlew ${CI_TASK:-ciCheck} ${goal} "${@}" -Plog-test-progress=true --stacktrace
