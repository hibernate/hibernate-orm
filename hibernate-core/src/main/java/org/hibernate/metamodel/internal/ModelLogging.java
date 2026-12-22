package org.hibernate.metamodel.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;

/// Runtime mapping model and JPA metamodel, covering attribute access and fetch options.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageIdBlock(min = 300000, max = 309999)
@SubSystemLogging(
		name = ModelLogging.NAME,
		description = "Runtime mapping model and JPA metamodel, covering attribute access and fetch options"
)
@Internal
public interface ModelLogging {
	String NAME = SubSystemLogging.BASE + ".model";
}
