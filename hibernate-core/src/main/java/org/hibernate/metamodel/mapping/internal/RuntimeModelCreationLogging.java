package org.hibernate.metamodel.mapping.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.SubSystemLogging;

import org.jboss.logging.Logger;

/// Building the runtime mapping model.
///
/// @since 9.0
///
/// @author Steve Ebersole
@SubSystemLogging(
		name = RuntimeModelCreationLogging.NAME,
		description = "Building the runtime mapping model"
)
@Internal
public interface RuntimeModelCreationLogging {
	String NAME = SubSystemLogging.BASE + ".model.runtime.creation";

	Logger RUNTIME_MODEL_CREATION_LOGGER = Logger.getLogger( NAME );
}
