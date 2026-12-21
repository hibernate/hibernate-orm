package org.hibernate.type.internal;

import org.hibernate.Internal;
import org.hibernate.boot.registry.classloading.spi.ClassLoadingException;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;

import org.jboss.logging.BasicLogger;
import org.jboss.logging.Logger;
import org.jboss.logging.annotations.Cause;
import org.jboss.logging.annotations.LogMessage;
import org.jboss.logging.annotations.Message;
import org.jboss.logging.annotations.MessageLogger;
import org.jboss.logging.annotations.ValidIdRange;

import java.lang.invoke.MethodHandles;
import java.util.Locale;

import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Type registration and resolution, JSON column types and JDBC support for Java Time types.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 310000, max = 314999)
@ValidIdRange(min = 310001, max = 310099)
@SubSystemLogging(
		name = TypeLogging.NAME,
		description = "Type registration and resolution, JSON column types and JDBC support for Java Time types"
)
@Internal
public interface TypeLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".type";

	TypeLogging TYPE_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			TypeLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "java.sql.Types mapped the same code [%s] multiple times; was [%s]; now [%s]")
	void javaSqlTypesMappedSameCodeMultipleTimes(int code, String old, String name);

	@LogMessage(level = WARN)
	@Message(id = 310001, value = "Could not resolve type name [%s] as Java type")
	void unableToResolveJavaTypeName(String typeName, @Cause ClassLoadingException exception);

	@LogMessage(level = WARN)
	@Message(
			id = 310002,
			value = "Invalid JSON column type [%s], was expecting [%s]; for efficiency schema should be migrate to JSON DDL type"
	)
	void invalidJsonColumnType(String actual, String expected);

	@LogMessage(level = WARN)
	@Message(
			id = 310004,
			value = "The driver/database represented by [%s] is known to not be JDBC 4.2 compliant because it does not implement the required direct JDBC support for Java Time type(s) [%s]. Hibernate will fall back to error-prone conversions to [%s]. Consider filing a bug report with the driver/database developers."
	)
	void nonCompliantDirectJavaTimeJdbcAccess(String dialect, String javaTimeTypes, String javaSqlTypes);

	@LogMessage(level = WARN)
	@Message(id = 310003, value = "Type [%s] defined no registration keys; ignoring")
	void ignoringTypeWithoutRegistrationKeys(Object type);

	@LogMessage(level = WARN)
	@Message(
			id = 310005,
			value = "The driver/database represented by [%s] is known to not implement direct JDBC support for Java Time type(s) [%s]. Hibernate will %s. Consider filing a feature request for this support with the driver/database developers."
	)
	void unsupportedDirectJavaTimeJdbcAccess(String dialect, String javaTimeTypes, String fallback);
}
