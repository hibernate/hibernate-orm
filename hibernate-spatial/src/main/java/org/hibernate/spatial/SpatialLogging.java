package org.hibernate.spatial;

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
import static org.jboss.logging.Logger.Level.INFO;
import static org.jboss.logging.annotations.Message.NONE;

/// Hibernate Spatial, covering its activation and the contribution of spatial types and functions.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageLogger(projectCode = SubSystemLogging.PROJECT_CODE)
@MessageIdBlock(min = 820000, max = 824999)
@ValidIdRange(min = 820001, max = 820099)
@SubSystemLogging(
		name = SpatialLogging.NAME,
		description = "Hibernate Spatial, covering its activation and the contribution of spatial types and functions"
)
@Internal
public interface SpatialLogging extends BasicLogger {
	String NAME = SubSystemLogging.BASE + ".spatial";

	SpatialLogging SPATIAL_LOGGER = Logger.getMessageLogger(
			MethodHandles.lookup(),
			SpatialLogging.class,
			NAME,
			Locale.ROOT
	);

	@LogMessage(level = INFO)
	@Message(id = 820001, value = "Hibernate Spatial integration enabled: %s")
	void spatialIntegrationEnabled(boolean enabled);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "hibernate-spatial adding type contributions from: %s")
	void contributingSpatialTypes(String source);

	@LogMessage(level = DEBUG)
	@Message(id = 820002, value = "Hibernate Spatial using Connection Finder for creating Oracle types: %s")
	void oracleConnectionFinder(String className);

	@LogMessage(level = DEBUG)
	@Message(id = NONE, value = "hibernate-spatial adding function contributions from: %s")
	void contributingSpatialFunctions(String source);
}
