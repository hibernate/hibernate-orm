package org.hibernate.engine.jdbc.batch.internal;

import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;

import org.hibernate.engine.jdbc.mutation.JdbcValueBindings;
import org.hibernate.engine.jdbc.mutation.group.PreparedStatementDetails;
import org.hibernate.engine.jdbc.mutation.spi.Binding;
import org.hibernate.engine.jdbc.spi.JdbcCoordinator;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.sql.exec.spi.JdbcParameterBinder;

import static org.hibernate.engine.jdbc.mutation.ParameterUsage.RESTRICT;
import static org.hibernate.internal.util.NullnessUtil.castNonNull;

/// One statement of a grouped batch whose rows must execute as a single
/// mutation. Prepare it for the first set of included rows and reuse it
/// for the final, possibly shorter batch by binding null keys for unused rows.
final class MultiRowStatement {
	private final PreparedStatementDetails details;
	private final JdbcCoordinator coordinator;
	private final IntFunction<String> batchSqlRenderer;
	private final SharedSessionContractImplementor session;
	private final List<List<Binding>> rows = new ArrayList<>();
	private final int maxRows;

	private int preparedRows;
	private String sql;
	private PreparedStatement statement;

	MultiRowStatement(PreparedStatementDetails details, JdbcCoordinator coordinator) {
		this.details = details;
		this.coordinator = coordinator;
		batchSqlRenderer = castNonNull( details.getBatchSqlRenderer() );
		session = (SharedSessionContractImplementor) coordinator.getJdbcSessionOwner();
		final int limit = session.getJdbcServices().getDialect().getParameterLimits().parameterCountLimit();
		final int width = details.getParameterBinders().size();
		maxRows = limit > 0 && width > 0 ? Math.max( 1, limit / width ) : Integer.MAX_VALUE;
	}

	void add(JdbcValueBindings bindings) {
		final var table = details.getMutatingTableDetails();
		final var group = bindings.getBindingGroup( table.getTableName() );
		rows.add( group == null ? List.of() : List.copyOf( group.getBindings() ) );
		bindings.afterStatement( table );
	}

	void execute() {
		try {
			int start = 0;
			while ( start < rows.size() ) {
				final int count = Math.min( maxRows, rows.size() - start );
				execute( start, count );
				start += count;
			}
		}
		finally {
			rows.clear();
		}
	}

	private void execute(int start, int count) {
		if ( preparedRows < count ) {
			releaseStatement();
			sql = count == 1 ? details.getSqlString() : batchSqlRenderer.apply( count );
			statement = coordinator.getMutationStatementPreparer().prepareStatement( sql, false );
			preparedRows = count;
		}
		session.getJdbcServices().getSqlStatementLogger().logStatement( sql );
		session.getJdbcSessionContext().getStatementObserver().performingSql( sql, -1 );
		final var binders = details.getParameterBinders();
		// Keep projected values typed. A null projected by a UNION arm may
		// change the inferred precision of every timestamp in that column.
		final var padding = count < preparedRows ? withoutKey( rows.get( start ) ) : List.<Binding>of();
		for ( int i = 0; i < preparedRows; i++ ) {
			final int offset = i * binders.size();
			final var row = i < count ? rows.get( start + i ) : padding;
			for ( var binding : row ) {
				binding.bind( statement, offset, session );
			}
			JdbcParameterBinder.bindSessionValues( statement, binders, offset, session );
		}
		coordinator.getResultSetReturn().executeUpdate( statement, sql );
	}

	private static List<Binding> withoutKey(List<Binding> row) {
		return row.stream()
				.map( binding -> binding.getValueDescriptor().getUsage() == RESTRICT
						? new Binding( binding.getColumnName(), null, binding.getValueDescriptor() )
						: binding )
				.toList();
	}

	void release() {
		releaseStatement();
		rows.clear();
	}

	private void releaseStatement() {
		if ( statement != null ) {
			coordinator.getLogicalConnection().getResourceRegistry().release( statement );
			statement = null;
			preparedRows = 0;
		}
	}
}
