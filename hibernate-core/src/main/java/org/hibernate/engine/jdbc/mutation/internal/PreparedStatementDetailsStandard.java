package org.hibernate.engine.jdbc.mutation.internal;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.function.IntFunction;
import java.util.function.Supplier;

import jakarta.annotation.Nullable;

import org.hibernate.engine.jdbc.mutation.group.PreparedStatementDetails;
import org.hibernate.engine.jdbc.mutation.group.PreparedStatementGroup;
import org.hibernate.engine.jdbc.spi.JdbcServices;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.jdbc.Expectation;
import org.hibernate.sql.exec.spi.JdbcParameterBinder;
import org.hibernate.sql.spi.mutation.jdbc.PreparableMutationOperation;
import org.hibernate.sql.spi.mutation.TableMapping;

/**
 * Describes a particular {@link PreparedStatement} within a {@linkplain PreparedStatementGroup group}
 *
 * @author Steve Ebersole
 */
public class PreparedStatementDetailsStandard implements PreparedStatementDetails {
	private final List<? extends JdbcParameterBinder> parameterBinders;
	private final TableMapping mutatingTableDetails;
	private final String sql;
	private final @Nullable IntFunction<String> batchSqlRenderer;
	private final Supplier<PreparedStatement> jdbcStatementCreator;
	private final Expectation expectation;
	private final JdbcServices jdbcServices;

	private PreparedStatement statement;

	private boolean toRelease;

	public PreparedStatementDetailsStandard(
			PreparableMutationOperation tableMutation,
			Supplier<PreparedStatement> jdbcStatementCreator,
			JdbcServices jdbcServices) {
		this(
				tableMutation,
				tableMutation.getSqlString(),
				jdbcStatementCreator,
				tableMutation.getExpectation(),
				jdbcServices
		);
	}

	public PreparedStatementDetailsStandard(
			PreparableMutationOperation tableMutation,
			String sql,
			Supplier<PreparedStatement> jdbcStatementCreator,
			Expectation expectation,
			JdbcServices jdbcServices) {
		this.parameterBinders = tableMutation.getParameterBinders();
		this.mutatingTableDetails = tableMutation.getTableDetails();
		this.sql = sql;
		this.batchSqlRenderer = tableMutation.getBatchSqlRenderer();
		this.jdbcStatementCreator = jdbcStatementCreator;
		this.expectation = expectation;
		this.jdbcServices = jdbcServices;
	}

	@Override
	public List<? extends JdbcParameterBinder> getParameterBinders() {
		return parameterBinders;
	}

	@Override
	public TableMapping getMutatingTableDetails() {
		return mutatingTableDetails;
	}

	@Override
	public void releaseStatement(SharedSessionContractImplementor session) {
		if ( statement != null ) {
			final var jdbcCoordinator = session.getJdbcCoordinator();
			jdbcCoordinator.getLogicalConnection().getResourceRegistry().release( statement );
			statement = null;
			toRelease = false;
			jdbcCoordinator.afterStatementExecution();
		}
	}

	@Override
	public @Nullable IntFunction<String> getBatchSqlRenderer() {
		return batchSqlRenderer;
	}

	@Override
	public String getSqlString() {
		return sql;
	}

	@Override
	public PreparedStatement getStatement() {
		return statement;
	}

	@Override
	public PreparedStatement resolveStatement() {
		if ( statement == null ) {
			toRelease = true;
			statement = jdbcStatementCreator.get();
			try {
				expectation.prepare( statement );
			}
			catch (SQLException e) {
				throw jdbcServices.getSqlExceptionHelper().convert(
						e,
						"Unable to prepare for expectation",
						sql
				);
			}
		}
		return statement;
	}

	@Override
	public Expectation getExpectation() {
		return expectation;
	}

	@Override
	public boolean toRelease() {
		return toRelease;
	}

	@Override
	public String toString() {
		return "PreparedStatementDetails(" + sql + ")";
	}
}
