package org.hibernate.loader.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;

import org.jboss.logging.Logger;

/// Loading of entities and collections, covering entity, collection, lazy and multi-key loading.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageIdBlock(min = 720000, max = 729999)
@SubSystemLogging(
		name = LoaderLogging.NAME,
		description = "Loading of entities and collections, covering entity, collection, lazy and multi-key loading"
)
@Internal
public interface LoaderLogging {
	String NAME = SubSystemLogging.BASE + ".loader";

	Logger LOADER_LOGGER = Logger.getLogger( NAME );
}
