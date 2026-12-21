package org.hibernate.boot.mapping.internal.categorize;

import org.hibernate.Internal;
import org.hibernate.internal.log.SubSystemLogging;

import org.jboss.logging.Logger;

/// Identifying entity hierarchies and managed types from mapping sources.
///
/// @since 9.0
/// @author Steve Ebersole
@SubSystemLogging(
		name = CategorizationLogging.NAME,
		description = "Identifying entity hierarchies and managed types from mapping sources"
)
@Internal
public interface CategorizationLogging {
	String NAME = SubSystemLogging.BASE + ".boot.mapping.categorization";
	Logger CATEGORIZATION_LOGGER = Logger.getLogger( NAME );
}
