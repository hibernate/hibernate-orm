package org.hibernate.sql;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;

/// Generated SQL, covering the static SQL of entities and collections.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageIdBlock(min = 710000, max = 714999)
@SubSystemLogging(
		name = SqlLogging.NAME,
		description = "Generated SQL, covering the static SQL of entities and collections"
)
@Internal
public interface SqlLogging {
	String NAME = SubSystemLogging.BASE + ".sql";
}
