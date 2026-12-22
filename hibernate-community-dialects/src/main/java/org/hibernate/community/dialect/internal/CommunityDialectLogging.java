package org.hibernate.community.dialect.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.SubSystemLogging;

import org.jboss.logging.BasicLogger;
import org.jboss.logging.Logger;
import org.jboss.logging.annotations.LogMessage;
import org.jboss.logging.annotations.Message;
import org.jboss.logging.annotations.MessageLogger;
import org.jboss.logging.annotations.ValidIdRange;

import java.lang.invoke.MethodHandles;
import java.util.Locale;

import static org.jboss.logging.Logger.Level.WARN;

/// Behavior specific to the community dialects.
///
/// Contributes to the `dialect` category, whose block of message ids is declared
/// by the core dialect logger. This logger owns the second direct range of that block.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@ValidIdRange(min = 410101, max = 410199)
@SubSystemLogging(
		name = CommunityDialectLogging.NAME,
		description = "Behavior specific to the community dialects"
)
@Internal
public interface CommunityDialectLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".dialect";

	CommunityDialectLogging COMMUNITY_DIALECT_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			CommunityDialectLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = WARN)
	@Message(
			id = 410101,
			value = "The %s.%s.%s version of H2 implements temporary table creation such that it commits current transaction;multi-table, bulk HQL/JPQL will not work properly"
	)
	void legacyH2TemporaryTableCommit(int major, int minor, int micro);
}
