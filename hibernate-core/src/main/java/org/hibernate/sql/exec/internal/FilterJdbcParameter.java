package org.hibernate.sql.exec.internal;

import java.util.List;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.internal.SqlTypedMappingImpl;
import org.hibernate.sql.ast.spi.query.predicate.FilterPredicate.FilterFragmentParameter;
import org.hibernate.sql.exec.ExecutionException;
import org.hibernate.sql.exec.spi.SessionJdbcParameter;

/// A filter parameter read from the session executing the statement.
/// For an expanded parameter list, each JDBC parameter reads one element.
public final class FilterJdbcParameter extends SessionJdbcParameter {
	private final String filterName;
	private final String parameterName;
	private final int valueIndex;

	public FilterJdbcParameter(@Nonnull FilterFragmentParameter parameter) {
		this( parameter, -1 );
	}

	public FilterJdbcParameter(@Nonnull FilterFragmentParameter parameter, int valueIndex) {
		super( new SqlTypedMappingImpl( parameter.getValueMapping() ) );
		filterName = parameter.getFilterName();
		parameterName = parameter.getParameterName();
		this.valueIndex = valueIndex;
	}

	@Nullable
	@Override
	protected Object getSessionValue(@Nonnull SharedSessionContractImplementor session) {
		final var filter = session.getLoadQueryInfluencers().getEnabledFilter( filterName );
		if ( filter == null ) {
			throw new ExecutionException( "Filter '" + filterName + "' is not enabled" );
		}
		final var value = filter.getParameterValue( parameterName );
		if ( valueIndex < 0 ) {
			return value;
		}
		else if ( value instanceof List<?> list ) {
			return list.get( valueIndex );
		}
		else {
			final var iterator = ((Iterable<?>) value).iterator();
			for ( int i = 0; i < valueIndex; i++ ) {
				iterator.next();
			}
			return iterator.next();
		}
	}
}
