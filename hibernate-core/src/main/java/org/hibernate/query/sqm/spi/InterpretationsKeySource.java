package org.hibernate.query.sqm.spi;

import jakarta.annotation.Nullable;
import org.hibernate.query.spi.QueryParameterBindings;

// Used by Hibernate Reactive
public interface InterpretationsKeySource extends CacheabilityInfluencers {
	@Nullable
	Class<?> getResultType();

	QueryParameterBindings getQueryParameterBindings();
}
