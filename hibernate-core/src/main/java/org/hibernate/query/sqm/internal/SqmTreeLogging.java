package org.hibernate.query.sqm.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.SubSystemLogging;
import org.hibernate.query.internal.QueryLogging;

/// The category on which SQM trees are printed.
///
/// @since 9.0
///
/// @author Steve Ebersole
@SubSystemLogging(
		name = SqmTreeLogging.NAME,
		description = "The semantic query model (SQM) tree of each interpreted query",
		usage = "Enable TRACE to print the tree. The output is verbose and produced for every query interpretation."
)
@Internal
public interface SqmTreeLogging {
	String NAME = QueryLogging.NAME + ".sqm.ast";
}
