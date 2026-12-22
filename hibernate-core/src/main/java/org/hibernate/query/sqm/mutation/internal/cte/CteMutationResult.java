package org.hibernate.query.sqm.mutation.internal.cte;

import java.util.List;

import jakarta.annotation.Nullable;

import org.hibernate.metamodel.mapping.SqlExpressible;
import org.hibernate.persister.state.spi.MutationLog;
import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.sqm.internal.SqmJdbcExecutionContextAdapter;
import org.hibernate.query.sqm.mutation.internal.SqmMutationStrategyHelper;
import org.hibernate.sql.ast.spi.query.cte.CteColumn;
import org.hibernate.sql.ast.spi.query.cte.CteStatement;
import org.hibernate.sql.ast.spi.query.cte.CteTable;
import org.hibernate.sql.ast.spi.query.cte.CteTableGroup;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;
import org.hibernate.sql.exec.spi.JdbcSelect;
import org.hibernate.sql.results.graph.basic.BasicResult;
import org.hibernate.sql.results.internal.RowTransformerSingularReturnImpl;
import org.hibernate.sql.results.internal.SqlSelectionImpl;
import org.hibernate.sql.results.spi.ListResultsConsumer;

/// Count and, when requested, log the same set of entity keys. For an insert
/// these are returned by the root insert. For an update or delete they come
/// from the matching id CTE, independent of how many tables were modified.
record CteMutationResult(@Nullable MutationLog log, MutationLog.Change change) {
	static final CteMutationResult COUNT_ONLY = new CteMutationResult( null, MutationLog.Change.NONE );

	void applyTo(SelectStatement statement, CteTable keys, Expression count) {
		if ( log != null ) {
			final var append = log.append( SqmMutationStrategyHelper.selectReturnedKeys( keys ), change );
			// Some dialects require every data-modifying CTE to expose a column.
			// The log guarantees exactly one row per key, so count its output.
			final var column = append.getTargetColumns().get( 0 );
			append.applyReturningColumns( List.of( column ) );
			keys = new CteTable( "hib_logged", List.of( new CteColumn( "k", column.getJdbcMapping() ) ) );
			statement.addCteStatement( new CteStatement( keys, append ) );
		}
		statement.getDomainResultDescriptors()
				.add( new BasicResult<>( 0, null, ( (SqlExpressible) count ).getJdbcMapping() ) );
		final var query = statement.getQuerySpec();
		query.getSelectClause().addSqlSelection( new SqlSelectionImpl( 0, count ) );
		query.getFromClause().addRoot( new CteTableGroup( new NamedTableReference( keys.getTableExpression(), "id" ) ) );
	}

	int execute(JdbcSelect select, JdbcParameterBindings bindings, DomainQueryExecutionContext context) {
		final var session = context.getSession();
		session.autoFlushIfRequired( select.getAffectedTableNames() );
		if ( log != null ) {
			log.beginStatement( session );
		}
		final var rows = session.getFactory().getJdbcServices().getJdbcSelectExecutor().list(
				select,
				bindings,
				SqmJdbcExecutionContextAdapter.omittingLockingAndPaging( context ),
				RowTransformerSingularReturnImpl.instance(),
				null,
				ListResultsConsumer.UniqueSemantic.NONE,
				1
		);
		final int count = ( (Number) rows.get( 0 ) ).intValue();
		if ( count != 0 && log != null ) {
			log.recordChange( change, session );
		}
		return count;
	}
}
