package org.hibernate.metamodel.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;

import org.jboss.logging.BasicLogger;
import org.jboss.logging.Logger;
import org.jboss.logging.annotations.LogMessage;
import org.jboss.logging.annotations.Message;
import org.jboss.logging.annotations.MessageLogger;
import org.jboss.logging.annotations.ValidIdRange;

import java.lang.invoke.MethodHandles;
import java.util.Locale;

import static org.jboss.logging.Logger.Level.ERROR;
import static org.jboss.logging.Logger.Level.WARN;

/// Locating and injecting generated static metamodel fields.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 303100, max = 303199)
@ValidIdRange(min = 303101, max = 303199)
@SubSystemLogging(
		name = StaticMetamodelLogging.NAME,
		description = "Locating and injecting generated static metamodel fields"
)
@Internal
public interface StaticMetamodelLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".model.metamodel.static";

	StaticMetamodelLogging STATIC_METAMODEL_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			StaticMetamodelLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(id = 303101, value = "Unable to locate static metamodel field: %s.%s")
	void unableToLocateStaticMetamodelField(String className, String fieldName);

	@LogMessage(level = ERROR)
	@Message(
			id = 303102,
			value = "Illegal argument on static metamodel field injection: %s#%s; expected type: %s; encountered type: %s"
	)
	void staticMetamodelFieldTypeMismatch( String name, String name2, String name3, String name4);
}
