package org.hibernate.engine.jdbc.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.SubSystemLogging;

/// The category on which slow SQL statements are logged.
///
/// @since 9.0
///
/// @author Steve Ebersole
@SubSystemLogging(
		name = SlowSqlStatementLogging.NAME,
		description = "SQL statements which took longer than the configured slow statement threshold",
		usage = "Enable INFO and configure the slow SQL logging threshold. Nothing is logged while the threshold is not set.",
		related = SqlStatementLogging.NAME
)
@Internal
public interface SlowSqlStatementLogging {
	String NAME = "org.hibernate.SQL_SLOW";
}
