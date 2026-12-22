package org.hibernate.engine.jdbc.connections.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;

/// JDBC connections, covering connection access, connection providers and connection pools.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageIdBlock(min = 400000, max = 404999)
@SubSystemLogging(
		name = ConnectionsLogging.NAME,
		description = "JDBC connections, covering connection access, connection providers and connection pools"
)
@Internal
public interface ConnectionsLogging {
	String NAME = SubSystemLogging.BASE + ".connections";
}
