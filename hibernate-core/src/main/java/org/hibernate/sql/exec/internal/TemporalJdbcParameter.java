package org.hibernate.sql.exec.internal;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.SqlTypedMapping;
import org.hibernate.sql.exec.ExecutionException;
import org.hibernate.sql.exec.spi.SessionJdbcParameter;

/**
 * JdbcParameter for temporal restrictions, bound to the changeset
 * the session reads at, or to its current changeset.
 *
 * @author Gavin King
 */
public class TemporalJdbcParameter extends SessionJdbcParameter {
	private final boolean current;

	public TemporalJdbcParameter(@Nonnull SqlTypedMapping sqlTypedMapping) {
		this( sqlTypedMapping, false );
	}

	/**
	 * @param current whether the parameter is bound to the current changeset,
	 * whatever changeset the session reads at
	 */
	public TemporalJdbcParameter(@Nonnull SqlTypedMapping sqlTypedMapping, boolean current) {
		super( sqlTypedMapping );
		this.current = current;
	}

	@Nonnull
	@Override
	protected Object getSessionValue(@Nonnull SharedSessionContractImplementor session) {
		final Object historicalChangeset = getCacheKeyValue( session );
		final Object changeset =
				historicalChangeset != null
						? historicalChangeset
						: session.getCurrentChangesetIdentifier();
		if ( changeset == null ) {
			throw new ExecutionException( "JDBC parameter value not bound - " + this );
		}
		return changeset;
	}

	/// The historical changeset bound by this parameter, or null for a current
	/// read, whose cached results are invalidated by every later changeset.
	@Nullable
	@Override
	protected Object getCacheKeyValue(@Nonnull SharedSessionContractImplementor session) {
		return current ? null : session.getLoadQueryInfluencers().getTemporalIdentifier();
	}
}
