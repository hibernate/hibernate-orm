package org.hibernate.query.internal;

import org.hibernate.Internal;
import org.hibernate.internal.log.SubSystemLogging;

/// The category on which the available HQL functions are listed.
///
/// @since 9.0
///
/// @author Steve Ebersole
@SubSystemLogging(
		name = HqlFunctionsLogging.NAME,
		description = "The HQL functions registered for the dialect in use, listed once as the SessionFactory starts",
		usage = "Enable DEBUG to list every registered function with its signature."
)
@Internal
public interface HqlFunctionsLogging {
	String NAME = "org.hibernate.HQL_FUNCTIONS";
}
