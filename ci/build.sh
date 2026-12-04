#! /bin/bash

DIR="$( cd "$( dirname "${BASH_SOURCE[0]}" )" >/dev/null 2>&1 && pwd )"

source "$DIR/db-params.sh"

if [ "$RDBMS" == "db2_tz" ]; then
  # The non-UTC server is for the carrier probes. The ordinary suite assumes
  # that the JVM and database agree on the current local date and time.
  logAndExec ./gradlew :hibernate-core:test ${goal} "${@}" \
    --tests 'org.hibernate.orm.test.type.temporal.preservation.ZzCarrierProbe' \
    --tests 'org.hibernate.orm.test.type.temporal.preservation.ZzDialectCarrierProbe' \
    -Plog-test-progress=true --stacktrace
  exit $?
fi

logAndExec ./gradlew ciCheck ${goal} "${@}" -Plog-test-progress=true --stacktrace
