package org.hibernate.resource.jdbc.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;

/// JDBC resources, covering the logical connection and the registry of statements, result sets and LOBs.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageIdBlock(min = 424000, max = 424999)
@SubSystemLogging(
		name = JdbcResourceLogging.NAME,
		description = "JDBC resources, covering the logical connection and the registry of statements, result sets and LOBs"
)
@Internal
public interface JdbcResourceLogging {
	String NAME = SubSystemLogging.BASE + ".jdbc.resource";
}
