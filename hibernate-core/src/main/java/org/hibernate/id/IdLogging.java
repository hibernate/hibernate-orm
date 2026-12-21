package org.hibernate.id;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;

/// Identifiers, covering identifier generation and natural identifiers.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageIdBlock(min = 320000, max = 324999)
@SubSystemLogging(
		name = IdLogging.NAME,
		description = "Identifiers, covering identifier generation and natural identifiers"
)
@Internal
public interface IdLogging {
	String NAME = SubSystemLogging.BASE + ".id";
}
