package org.hibernate.sql.results.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.SubSystemLogging;

import org.jboss.logging.Logger;


/// Logger for DomainResult related messages. This includes messages related to:
/// * creation of the DomainResult / Fetch nodes
/// * creation of Initializer / DomainResultAssembler delegates
/// * processing of values from JDBC and cache via Initializer / DomainResultAssembler
///
/// @author Steve Ebersole
@SubSystemLogging(
		name = ResultsLogger.LOGGER_NAME,
		description = "Logging related to DomainResult graphs which build individual parts of the domain model from JDBC or from cache"
)
@Internal
public interface ResultsLogger {
	String LOGGER_NAME = SubSystemLogging.BASE + ".results";

	Logger RESULTS_LOGGER = Logger.getLogger( LOGGER_NAME );

	// todo (6.0) : make sure sql result processing classes use this logger

	static String subLoggerName(String subName) {
		return LOGGER_NAME + "." + subName;
	}

	static Logger subLogger(String subName) {
		return Logger.getLogger( subLoggerName( subName ) );
	}

}
