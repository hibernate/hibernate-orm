package org.hibernate.type.descriptor;

import org.hibernate.Internal;
import org.hibernate.internal.log.SubSystemLogging;

import org.jboss.logging.Logger;

@SubSystemLogging(
		name = JdbcExtractingLogging.NAME,
		description = "Logging of JDBC value extraction",
		usage = "Enable TRACE to see each value read from a JDBC result. Values can contain sensitive data, and the output is produced for every column of every row.",
		related = "org.hibernate.SQL"
)
@Internal
public interface JdbcExtractingLogging {
	String NAME = SubSystemLogging.BASE + ".jdbc.extract";

	Logger LOGGER = Logger.getLogger( NAME );

	static void logExtracted(int jdbcPosition, int typeCode, Object value) {
		if ( LOGGER.isTraceEnabled() ) {
			JdbcExtractingLogging.LOGGER.tracef(
					"extracted value (%s:%s) -> [%s]",
					jdbcPosition,
					JdbcTypeNameMapper.getTypeName( typeCode ),
					value
			);
		}
	}

	static void logNullExtracted(int jdbcPosition, int typeCode) {
		if ( LOGGER.isTraceEnabled() ) {
			JdbcExtractingLogging.LOGGER.tracef(
					"extracted value (%s:%s) -> [null]",
					jdbcPosition,
					JdbcTypeNameMapper.getTypeName( typeCode )
			);
		}
	}

	static void logExtracted(String callableParamName, int typeCode, Object value) {
		if ( LOGGER.isTraceEnabled() ) {
			JdbcExtractingLogging.LOGGER.tracef(
					"extracted value (%s:%s) -> [%s]",
					callableParamName,
					JdbcTypeNameMapper.getTypeName( typeCode ),
					value
			);
		}
	}

	static void logNullExtracted(String callableParamName, int typeCode) {
		if ( LOGGER.isTraceEnabled() ) {
			JdbcExtractingLogging.LOGGER.tracef(
					"extracted value (%s:%s) -> [null]",
					callableParamName,
					JdbcTypeNameMapper.getTypeName( typeCode )
			);
		}
	}

}
