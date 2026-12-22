package org.hibernate.sql.ast.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.SubSystemLogging;

import org.jboss.logging.Logger;


/**
 * Dedicated logger for rendering a SQL AST
 *
 * @author Steve Ebersole
 */
@SubSystemLogging(
		name = SqlAstTreeLogger.LOGGER_NAME,
		description = "Logging related to the processing of SQL AST trees"
)
@Internal
public interface SqlAstTreeLogger {
	String LOGGER_NAME = SubSystemLogging.BASE + ".sql.ast.tree";

	/**
	 * Static access to the logging instance
	 */
	Logger INSTANCE = Logger.getLogger( LOGGER_NAME );

}
