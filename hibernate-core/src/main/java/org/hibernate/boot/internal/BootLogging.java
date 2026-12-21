package org.hibernate.boot.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;

/// Bootstrap, covering configuration, class loading, scanning, XML and mapping processing.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageIdBlock(min = 210000, max = 219999)
@SubSystemLogging(
		name = BootLogging.NAME,
		description = "Bootstrap, covering configuration, class loading, scanning, XML and mapping processing"
)
@Internal
public interface BootLogging {
	String NAME = SubSystemLogging.BASE + ".boot";
}
