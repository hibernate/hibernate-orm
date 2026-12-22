package org.hibernate.engine.jdbc.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.SubSystemLogging;

/// The category on which every SQL statement is logged.
///
/// @since 9.0
///
/// @author Steve Ebersole
@SubSystemLogging(
		name = SqlStatementLogging.NAME,
		description = "Every SQL statement sent to the database",
		usage = "Enable DEBUG to see each statement as it is executed. Parameter values are not included; see org.hibernate.orm.jdbc.bind.",
		related = { SubSystemLogging.BASE + ".jdbc.bind", SlowSqlStatementLogging.NAME }
)
@Internal
public interface SqlStatementLogging {
	String NAME = "org.hibernate.SQL";
}
