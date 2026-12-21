package org.hibernate.jpa.internal.util;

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

import static org.jboss.logging.Logger.Level.DEBUG;
import static org.jboss.logging.Logger.Level.TRACE;
import static org.jboss.logging.annotations.Message.NONE;

/// Interpretation of flush mode settings and conversion between Hibernate and JPA flush modes.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 503000, max = 503999)
@ValidIdRange(min = 503001, max = 503099)
@SubSystemLogging(
		name = FlushModeLogging.NAME,
		description = "Interpretation of flush mode settings and conversion between Hibernate and JPA flush modes"
)
@Internal
public interface FlushModeLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".session.flushmode";

	FlushModeLogging FLUSH_MODE_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			FlushModeLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Attempting to interpret external setting [%s] as FlushMode name")
	void interpretingSettingAsHibernateFlushMode(String externalName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Attempting to interpret external setting [%s] as FlushModeType name")
	void interpretingSettingAsJpaFlushModeType(String externalName);

	@LogMessage(level = DEBUG)
	@Message(
			id = 503001,
			value = "Interpreting Hibernate 'FlushMode.ALWAYS' as JPA 'FlushModeType.AUTO'(may cause problems if relying on FlushMode.ALWAYS-specific behavior)"
	)
	void interpretingFlushModeAlwaysAsJpaAuto();

	@LogMessage(level = DEBUG)
	@Message(
			id = 503002,
			value = "Interpreting Hibernate 'FlushMode.MANUAL' as JPA 'FlushModeType.COMMIT'(may cause problems if relying on FlushMode.MANUAL-specific behavior)"
	)
	void interpretingFlushModeManualAsJpaCommit();
}
