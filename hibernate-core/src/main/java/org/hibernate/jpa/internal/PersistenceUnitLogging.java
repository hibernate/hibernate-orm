package org.hibernate.jpa.internal;

import org.hibernate.Internal;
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
import static org.jboss.logging.Logger.Level.INFO;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// Parsing persistence.xml, identifying persistence units and selecting a provider.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 214200, max = 214299)
@ValidIdRange(min = 214201, max = 214299)
@SubSystemLogging(
		name = PersistenceUnitLogging.NAME,
		description = "Parsing persistence.xml, identifying persistence units and selecting a provider"
)
@Internal
public interface PersistenceUnitLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".boot.jpa.unit";

	PersistenceUnitLogging PERSISTENCE_UNIT_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			PersistenceUnitLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Attempting to locate persistence unit descriptor for persistenceUnitName : %s")
	void locatingPersistenceUnit(String persistenceUnitName);

	@LogMessage(level = INFO)
	@Message(id = 214201, value = "Could not find any META-INF/persistence.xml file in the classpath")
	void unableToFindPersistenceXmlOnClasspath();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Attempting to parse persistence.xml file : %s")
	void parsingPersistenceXml(String url);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Persistence unit name from persistence.xml: '%s'")
	void persistenceUnitNameFromXml(String name);

	@LogMessage(level = WARN)
	@Message(
			id = 214202,
			value = "Encountered multiple persistence-unit stanzas defining same name [%s]; persistence-unit names must be unique"
	)
	void duplicatePersistenceUnitName(String name);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Unable to locate persistence units")
	void unableToLocatePersistenceUnits(@Cause Throwable t);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Located and parsed %s persistence units; checking each")
	void persistenceUnitsLocatedAndParsed(int count);

	@LogMessage(level = TRACE)
	@Message(
			id = NONE,
			value = "Checking persistence-unit [name=%s, explicit-provider=%s] against incoming persistence unit name [%s]"
	)
	void checkingPersistenceUnitName(String name, String explicitProvider, String incomingName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Excluding from consideration due to name mismatch")
	void excludingPersistenceUnitOnNameMismatch();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Checking requested PersistenceProvider name [%s] against Hibernate provider names")
	void checkingRequestedPersistenceProviderName(String requestedProviderName);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Integration provided explicit PersistenceProvider [%s]")
	void integrationProvidedExplicitPersistenceProvider(String providerName);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "No PersistenceProvider explicitly requested, assuming Hibernate")
	void noPersistenceProviderExplicitlySpecified();

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "Persistence-unit [%s] requested PersistenceProvider [%s]")
	void persistenceUnitRequestedPersistenceProvider(String persistenceUnitName, String providerName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Excluding from consideration due to provider mismatch")
	void excludingPersistenceUnitOnProviderMismatch();

	@LogMessage(level = DEBUG)
	@Message(id = 214203, value = "Found no matching persistence units")
	void noMatchingPersistenceUnits();

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Could not obtain matching persistence unit, returning %s")
	void unableToObtainPersistenceUnit(String result);

	@LogMessage(level = INFO)
	@Message(id = 214204, value = "Processing PersistenceUnitInfo [name: %s]")
	void processingPersistenceUnitInfo(String persistenceUnitName);

	@LogMessage(level = DEBUG)
	@Message(id = 214205, value = "%s")
	void processingPersistenceUnitInfoDetails(String string);
}
