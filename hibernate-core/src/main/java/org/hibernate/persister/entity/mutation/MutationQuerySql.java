package org.hibernate.persister.entity.mutation;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import jakarta.annotation.Nullable;

import org.hibernate.engine.jdbc.Size;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.SqlExpressible;
import org.hibernate.type.descriptor.ValueBinder;

/// A statement built from SQL text and parameter values, which state-management
/// strategies execute on behalf of mutation queries.
///
/// @author Gavin King
/// @since 8.1
final class MutationQuerySql {
	private final SessionFactoryImplementor factory;

	private final StringBuilder text = new StringBuilder();
	private final List<Object> values = new ArrayList<>();
	private final List<JdbcMapping> types = new ArrayList<>();

	MutationQuerySql(SessionFactoryImplementor factory) {
		this.factory = factory;
	}

	MutationQuerySql append(String string) {
		text.append( string );
		return this;
	}

	MutationQuerySql append(char character) {
		text.append( character );
		return this;
	}

	MutationQuerySql append(int number) {
		text.append( number );
		return this;
	}

	MutationQuerySql parameter(@Nullable Object value, JdbcMapping jdbcMapping) {
		values.add( value );
		types.add( jdbcMapping );
		text.append( factory.getParameterMarkerStrategy().createMarker( values.size(), jdbcMapping.getJdbcType() ) );
		return this;
	}

	/// A parameter of a select list, cast to the type of the column it is inserted into,
	/// since some databases do not infer the type of a parameter of a select list.
	MutationQuerySql castParameter(@Nullable Object value, JdbcMapping jdbcMapping, Size size) {
		final var ddlTypeRegistry = factory.getTypeConfiguration().getDdlTypeRegistry();
		final String castTypeName =
				ddlTypeRegistry.getDescriptor( jdbcMapping.getJdbcType().getDdlTypeCode() )
						.getCastTypeName( size, (SqlExpressible) jdbcMapping, ddlTypeRegistry );
		return append( "cast(" ).parameter( value, jdbcMapping ).append( " as " ).append( castTypeName ).append( ')' );
	}

	int executeUpdate(SharedSessionContractImplementor session) {
		final String sql = text.toString();
		final var jdbcCoordinator = session.getJdbcCoordinator();
		final var statement = jdbcCoordinator.getStatementPreparer().prepareStatement( sql );
		try {
			bind( statement, session );
			return jdbcCoordinator.getResultSetReturn().executeUpdate( statement, sql );
		}
		catch (SQLException e) {
			throw session.getJdbcServices().getSqlExceptionHelper()
					.convert( e, "Could not maintain the state of entities modified by a mutation query", sql );
		}
		finally {
			jdbcCoordinator.getLogicalConnection().getResourceRegistry().release( statement );
			jdbcCoordinator.afterStatementExecution();
		}
	}

	/// @return the integer value of the single column of the first row, if any
	@Nullable Integer executeQuery(SharedSessionContractImplementor session) {
		final String sql = text.toString();
		final var jdbcCoordinator = session.getJdbcCoordinator();
		final var statement = jdbcCoordinator.getStatementPreparer().prepareStatement( sql );
		try {
			bind( statement, session );
			final ResultSet resultSet = jdbcCoordinator.getResultSetReturn().extract( statement, sql );
			try {
				return resultSet.next() ? resultSet.getInt( 1 ) : null;
			}
			finally {
				jdbcCoordinator.getLogicalConnection().getResourceRegistry().release( resultSet, statement );
			}
		}
		catch (SQLException e) {
			throw session.getJdbcServices().getSqlExceptionHelper()
					.convert( e, "Could not read the state of entities modified by a mutation query", sql );
		}
		finally {
			jdbcCoordinator.getLogicalConnection().getResourceRegistry().release( statement );
			jdbcCoordinator.afterStatementExecution();
		}
	}

	@SuppressWarnings("unchecked")
	private void bind(PreparedStatement statement, SharedSessionContractImplementor session) throws SQLException {
		for ( int i = 0; i < values.size(); i++ ) {
			( (ValueBinder<Object>) types.get( i ).getJdbcValueBinder() )
					.bind( statement, values.get( i ), i + 1, session );
		}
	}
}
