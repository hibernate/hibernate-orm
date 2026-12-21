package org.hibernate.event.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;

/// The event system, covering event listener registration.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageIdBlock(min = 520000, max = 524999)
@SubSystemLogging(
		name = EventLogging.NAME,
		description = "The event system, covering event listener registration"
)
@Internal
public interface EventLogging {
	String NAME = SubSystemLogging.BASE + ".event";
}
