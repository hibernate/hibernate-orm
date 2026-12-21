package org.hibernate.jpa.internal;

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
import static org.jboss.logging.Logger.Level.WARN;
import static org.jboss.logging.annotations.Message.NONE;

/// JPA bootstrap entry points, EntityManagerFactory creation and schema generation requests.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 214000, max = 214999)
@ValidIdRange(min = 214001, max = 214099)
@SubSystemLogging(
		name = JpaBootLogging.NAME,
		description = "JPA bootstrap entry points, EntityManagerFactory creation and schema generation requests"
)
@Internal
public interface JpaBootLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".boot.jpa";

	JpaBootLogging JPA_BOOT_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			JpaBootLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(id = 214001, value = "Defining %s=true ignored in HEM")
	void flushBeforeCompletionSettingIgnored(String flushBeforeCompletion);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Starting createContainerEntityManagerFactory : %s")
	void creatingContainerEntityManagerFactory(String name);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Starting createEntityManagerFactory for persistenceUnitName %s")
	void creatingEntityManagerFactory(String persistenceUnitName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Starting generateSchema for persistenceUnitName %s")
	void generatingSchemaForPersistenceUnitName(String name);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Starting generateSchema : PUI.name=%s")
	void generatingSchemaForPersistenceUnitInfo(String name);
}
