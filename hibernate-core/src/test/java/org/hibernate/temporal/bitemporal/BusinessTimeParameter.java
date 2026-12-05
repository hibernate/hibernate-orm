package org.hibernate.temporal.bitemporal;

import java.time.Instant;

import jakarta.annotation.Nonnull;

import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.BasicValuedModelPart;
import org.hibernate.sql.exec.spi.SessionJdbcParameter;

/// A JDBC parameter bound to the [BusinessTime] of the session executing
/// the statement, or to the current instant if the session was created
/// without a `BusinessTime` or with a `null` business instant.
///
/// The business time is part of the key of a cached query result. The current
/// instant is too, since the rows in effect change as time passes, without
/// any write to the table: a result read at the current instant is never
/// read from the cache.
class BusinessTimeParameter extends SessionJdbcParameter {

	/// @param businessEffectivity the mapping of a business effectivity column
	BusinessTimeParameter(@Nonnull BasicValuedModelPart businessEffectivity) {
		super( businessEffectivity );
	}

	@Nonnull
	@Override
	protected Object getSessionValue(@Nonnull SharedSessionContractImplementor session) {
		final var businessTime =
				session.getLoadQueryInfluencers()
						.getCustomOption( BusinessTime.class );
		final var instant =
				businessTime == null || businessTime.instant() == null
						? Instant.now() : businessTime.instant();
		return getExpressionType().getJavaTypeDescriptor().wrap( instant, session );
	}
}
