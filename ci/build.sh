#! /bin/bash

DIR="$( cd "$( dirname "${BASH_SOURCE[0]}" )" >/dev/null 2>&1 && pwd )"

source "$DIR/db-params.sh"

if [ "$RDBMS" == "db2_non_utc" ]; then
  # The non-UTC server exercises UTC expressions. The ordinary suite assumes
  # that the JVM and database agree on the current local date and time.
  logAndExec ./gradlew :hibernate-core:test ${goal} "${@}" \
    --tests 'org.hibernate.orm.test.type.temporal.preservation.DB2CurrentInstantTests' \
    --tests 'org.hibernate.orm.test.type.temporal.preservation.DB2TemporalPreservationJdbcTests' \
    --tests 'org.hibernate.orm.test.type.temporal.preservation.TemporalPreservationSessionZoneTests' \
    -PtemporalPreservation -Dhibernate.test.db2.require_non_utc=true \
    -Plog-test-progress=true -Ptest.classBudgetSeconds=20 --stacktrace
  exit $?
fi

# CI_TASK selects what to run instead of all checks, for example:
#   ciCompile: compile all source sets only
#   ciDatabaseCheck: only the tests which use the selected database
logAndExec ./gradlew ${CI_TASK:-ciCheck} ${goal} "${@}" -Plog-test-progress=true -Ptest.classBudgetSeconds=20 --stacktrace
