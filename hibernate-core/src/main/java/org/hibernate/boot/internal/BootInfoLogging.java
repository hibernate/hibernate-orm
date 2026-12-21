package org.hibernate.boot.internal;

import org.hibernate.engine.jdbc.connections.spi.DatabaseConnectionInfo;
import org.hibernate.internal.log.InfoLogging;

import static org.hibernate.internal.log.InfoLogging.INFO_LOGGER;

/// Centralized logging for details we log as `INFO` on bootstrap which certain
/// environments routinely want to suppress.  Using the dedicated [category-name][#CATEGORY_NAME]
/// here allows that.
///
/// @see InfoLogging
///
/// @since 8.0
/// @author Steve Ebersole
public class BootInfoLogging {
	public static final String CATEGORY_NAME = InfoLogging.NAME;

	/// Logs the `Hibernate ORM core version {version}` message using the
	/// {@value #CATEGORY_NAME} category name.
	///
	/// @see InfoLogging#hibernateVersion(String)
	public static void logVersion(String version) {
		INFO_LOGGER.hibernateVersion( version );
	}

	/// Logs the `Database info: {details}` message using the
	/// {@value #CATEGORY_NAME} category name.
	///
	/// @see InfoLogging#databaseConnectionInfo(String)
	public static void logConnectionInfo(DatabaseConnectionInfo databaseConnectionInfo) {
		INFO_LOGGER.databaseConnectionInfo( databaseConnectionInfo.toInfoString() );
	}
}
