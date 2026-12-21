package org.hibernate.boot.mapping.internal;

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

import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.annotations.Message.NONE;

/// Named queries, mutations, stored procedures and result-set mappings during bootstrap.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 215400, max = 215499)
@ValidIdRange(min = 215401, max = 215499)
@SubSystemLogging(
		name = BootMappingQueryLogging.NAME,
		description = "Named queries, mutations, stored procedures and result-set mappings during bootstrap"
)
@Internal
public interface BootMappingQueryLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".boot.mapping.query";

	BootMappingQueryLogging BOOT_MAPPING_QUERY_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			BootMappingQueryLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Binding named mutation query '%s' to [%s]")
	void bindingNamedMutation(String queryName, String bindingTarget);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Binding named native mutation query '%s' to [%s]")
	void bindingNamedNativeMutation(String queryName, String bindingTarget);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Binding named native query '%s' to [%s]")
	void bindingNamedNativeQuery(String queryName, String bindingTarget);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Binding named query '%s' to [%s]")
	void bindingNamedQuery(String queryName, String bindingTarget);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Bound named stored procedure query: %s => %s")
	void namedStoredProcedureQueryBound(String name, String procedure);

	@LogMessage(level = TRACE)
	@Message(
			id = NONE,
			value = "Generating InstantiationResultMappingMemento for JPA ConstructorResult(%s) for ResultSet mapping `%s`"
	)
	void generatingInstantiationResultMemento(String className, String mappingName);

	@LogMessage(level = TRACE)
	@Message(
			id = NONE,
			value = "Generating ScalarResultMappingMemento for JPA ColumnResult(%s) for ResultSet mapping `%s`"
	)
	void generatingScalarResultMemento(String columnName, String mappingName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Registered result-set mapping [%s] (%s)")
	void resultSetMappingRegistered(String name, String registration);
}
