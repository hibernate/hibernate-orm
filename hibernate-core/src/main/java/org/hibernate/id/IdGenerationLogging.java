package org.hibernate.id;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;

import org.jboss.logging.Logger;

/// Identifier generation, covering optimizers and sequence and table generators.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageIdBlock(min = 321000, max = 321999)
@SubSystemLogging(
		name = IdGenerationLogging.NAME,
		description = "Identifier generation, covering optimizers and sequence and table generators"
)
@Internal
public interface IdGenerationLogging {
	String NAME = SubSystemLogging.BASE + ".id.generation";

	Logger ID_GENERATION_LOGGER = Logger.getLogger( NAME );
}
