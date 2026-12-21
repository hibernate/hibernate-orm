package org.hibernate.bytecode.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.MessageIdBlock;
import org.hibernate.internal.log.SubSystemLogging;

/// Bytecode enhancement and attribute interception.
///
/// @since 9.0
///
/// @author Steve Ebersole
@MessageIdBlock(min = 340000, max = 344999)
@SubSystemLogging(
		name = BytecodeLogging.NAME,
		description = "Bytecode enhancement and attribute interception"
)
@Internal
public interface BytecodeLogging {
	String NAME = SubSystemLogging.BASE + ".bytecode";
}
