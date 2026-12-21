package org.hibernate.boot.mapping.internal;

import org.hibernate.Internal;
import org.hibernate.boot.model.relational.Namespace;
import org.hibernate.boot.model.relational.PhysicalNamespaceName;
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

import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Mapping input and registration, including imports, database namespaces and fetch profiles.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 215000, max = 215999)
@ValidIdRange(min = 215001, max = 215099)
@SubSystemLogging(
		name = BootMappingLogging.NAME,
		description = "Mapping input and registration, including imports, database namespaces and fetch profiles"
)
@Internal
public interface BootMappingLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".boot.mapping";

	BootMappingLogging BOOT_MAPPING_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			BootMappingLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Created database namespace [logicalName=%s, physicalName=%s]")
	void databaseNamespaceCreated(Namespace.LogicalNamespaceName logicalName, PhysicalNamespaceName physicalName);

	@LogMessage(level = WARN)
	@Message(id = 215001, value = "Duplicate fetch profile name '%s'")
	void duplicateFetchProfileName(String name);

	@LogMessage(level = TRACE)
	@Message(id = 215002, value = "Fetch profile [%s] defined by more than one source; using %s")
	void fetchProfileSourceSelected(String profileName, String source);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Registered filter definition [%s] (auto-enabled: %s, applies to load by key: %s)")
	void filterDefinitionRegistered(String name, boolean autoEnabled, boolean appliesToLoadByKey);

	@LogMessage(level = WARN)
	@Message(
			id = 215003,
			value = "'%1$s.%2$s' uses both @NotFound and FetchType.LAZY;@ManyToOne and @OneToOne associations mapped with @NotFound are forced to EAGER fetching"
	)
	void eagerFetchingForcedByNotFound(String entity, String association);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Import: %s -> %s")
	void importMapping(String importName, String className);

	@LogMessage(level = DEBUG)
	@Message(id = 215004, value = "Import name [%s] overrode previous [{%s}]")
	void previousImportOverridden(String importName, String previous);

	@LogMessage(level = DEBUG)
	@Message(id = 215005, value = "Overwrote existing registration [%s] for type definition.")
	void typeDefinitionRegistrationReplaced(String name);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Processing association property references")
	void processingAssociationPropertyReferences();

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Replacing Table registration(%s) : %s -> %s")
	void replacingTableRegistration(String logicalName, String previous, String table);
}
