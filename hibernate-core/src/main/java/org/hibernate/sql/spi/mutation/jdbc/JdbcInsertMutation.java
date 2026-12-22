package org.hibernate.sql.spi.mutation.jdbc;

import java.util.List;
import java.util.function.IntFunction;

import jakarta.annotation.Nullable;

import org.hibernate.Internal;
import org.hibernate.jdbc.Expectation;
import org.hibernate.sql.exec.spi.JdbcParameterBinder;
import org.hibernate.sql.spi.mutation.MutationTarget;
import org.hibernate.sql.spi.mutation.MutationType;
import org.hibernate.sql.spi.mutation.TableMapping;

/**
 * Descriptor for a table insert originating from a flush
 *
 * @author Steve Ebersole
 */
public final class JdbcInsertMutation extends AbstractJdbcMutation {
	private final @Nullable IntFunction<String> batchSqlRenderer;

	public JdbcInsertMutation(
			TableMapping tableDetails,
			MutationTarget mutationTarget,
			String sql,
			boolean callable,
			Expectation expectation,
			List<? extends JdbcParameterBinder> parameterBinders) {
		super( tableDetails, mutationTarget, sql, callable, expectation, parameterBinders );
		batchSqlRenderer = null;
	}

	@Internal
	public JdbcInsertMutation(JdbcInsertMutation insert, IntFunction<String> batchSqlRenderer) {
		super(
				insert.getTableDetails(),
				insert.getMutationTarget(),
				insert.getSqlString(),
				insert.isCallable(),
				insert.getExpectation(),
				insert.getParameterBinders()
		);
		this.batchSqlRenderer = batchSqlRenderer;
	}

	@Override
	public @Nullable IntFunction<String> getBatchSqlRenderer() {
		return batchSqlRenderer;
	}

	@Override
	public final MutationType getMutationType() {
		return MutationType.INSERT;
	}

	@Override
	public String toString() {
		return "JdbcInsertMutation(" + getTableDetails().getTableName() + ")";
	}
}
