package org.hibernate.sql.exec.internal;

import java.util.List;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.internal.SqlTypedMappingImpl;
import org.hibernate.sql.ast.spi.query.predicate.FilterPredicate.FilterFragmentParameter;
import org.hibernate.sql.exec.ExecutionException;
import org.hibernate.sql.exec.spi.JdbcParameterBinder;
import org.hibernate.sql.exec.spi.SessionJdbcParameter;
import org.hibernate.type.descriptor.ParameterContext;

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

	private FilterJdbcParameter(FilterJdbcParameter parameter, ParameterContext context) {
		super( parameter.getSqlTypedMapping(), context );
		filterName = parameter.filterName;
		parameterName = parameter.parameterName;
		valueIndex = parameter.valueIndex;
	}

	@Override
	public JdbcParameterBinder withParameterContext(ParameterContext context) {
		return new FilterJdbcParameter( this, context );
	}

	/// Obtain a binder which binds the value this parameter has in the given
	/// session now, whatever happens to the filter later.
	@Nonnull
	public JdbcParameterBinder captureSessionValue(@Nonnull SharedSessionContractImplementor session) {
		final var jdbcMapping = getExpressionType();
		final Object value = jdbcMapping.convertToRelationalValue( getSessionValue( session ) );
		return (statement, startPosition, jdbcParameterBindings, executionContext) ->
				bindValue( statement, startPosition, value, executionContext.getSession() );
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
