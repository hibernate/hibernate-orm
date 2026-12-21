package org.hibernate.engine.internal;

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

/// Natural identifier snapshots, resolution and cache maintenance.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 322000, max = 322999)
@ValidIdRange(min = 322001, max = 322099)
@SubSystemLogging(
		name = NaturalIdLogging.NAME,
		description = "Natural identifier snapshots, resolution and cache maintenance"
)
@Internal
public interface NaturalIdLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".id.natural";

	NaturalIdLogging NATURAL_ID_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			NaturalIdLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Resolved natural key [%s] -> primary key [%s] resolution in session cache for [%s]")
	void naturalIdResolvedInSessionCache(Object naturalId, Object pk, String entityName);

	@LogMessage(level = DEBUG)
	@Message(id = 322001, value = "Cached natural id resolution linked to missing entry in persistence context: %s")
	void missingEntityEntryForCachedNaturalId(String info);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Found natural key [%s] -> primary key [%s] xref in second-level cache for [%s]")
	void naturalIdResolvedInSecondLevelCache(Object naturalId, Object pk, String entityName);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Retrieving primary key of %s from database for natural id: %s")
	void retrievingPrimaryKeyForNaturalId(String entityName, Object naturalId);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Getting current natural-id snapshot state for `%s#%s")
	void retrievingCurrentNaturalIdSnapshot(String entityName, Object id);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Caching natural id resolution from load [%s] : %s -> %s")
	void cachingNaturalIdResolutionFromLoad(String entityName, Object naturalId, Object id);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Locally caching natural id resolution [%s] : %s -> %s")
	void cachingNaturalIdResolutionLocally(String entityName, Object naturalId, Object id);

	@LogMessage(level = TRACE)
	@Message(id = NONE, value = "Removing locally cached natural id resolution [%s] : %s -> %s")
	void removingLocallyCachedNaturalIdResolution(String entityName, Object naturalId, Object id);
}
