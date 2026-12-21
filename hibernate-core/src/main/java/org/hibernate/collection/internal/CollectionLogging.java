package org.hibernate.collection.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;

/// Persistent collections, covering queued operations, session attachment and collection wrappers.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageIdBlock(min = 540000, max = 544999)
@SubSystemLogging(
		name = CollectionLogging.NAME,
		description = "Persistent collections, covering queued operations, session attachment and collection wrappers"
)
@Internal
public interface CollectionLogging {
	String NAME = SubSystemLogging.BASE + ".collection";
}
