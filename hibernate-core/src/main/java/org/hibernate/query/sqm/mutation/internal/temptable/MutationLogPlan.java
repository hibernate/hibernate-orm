package org.hibernate.query.sqm.mutation.internal.temptable;

import java.util.List;

import jakarta.annotation.Nullable;

import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;
import org.hibernate.dialect.temptable.internal.TemporaryTable;
import org.hibernate.dialect.temptable.internal.TemporaryTableColumn;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.state.spi.MutationLog;
import org.hibernate.query.spi.QueryOptions;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.StandardTableGroup;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.exec.spi.ExecutionContext;
import org.hibernate.sql.exec.spi.JdbcOperationQueryMutation;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;
import org.hibernate.sql.results.internal.SqlSelectionImpl;

import static org.hibernate.query.sqm.mutation.internal.temptable.ExecuteWithTemporaryTableHelper.applyIdTableRestrictions;
import static org.hibernate.query.sqm.mutation.internal.temptable.ExecuteWithTemporaryTableHelper.saveIntoTemporaryTable;

/// A table-based mutation may write keys directly to the log, either by
/// using it as the id table or by logging generated identifiers as they
/// become available. Otherwise copy the keys before releasing the staging table.
record MutationLogPlan(
		MutationLog log,
		MutationLog.Change change,
		@Nullable JdbcOperationQueryMutation copy
) {
	static @Nullable MutationLogPlan forIdTable(
			MutationLog log,
			MutationLog.Change change,
			TemporaryTable table,
			@Nullable JdbcParameter sessionUid,
			EntityPersister target
	) {
		if ( log instanceof TableMutationLog tableLog && tableLog.getTable() == table ) {
			return new MutationLogPlan( log, change, null );
		}
		if ( change == MutationLog.Change.NONE ) {
			return null;
		}
		final int size = target.getIdentifierMapping().getJdbcTypeCount();
		return copying( log, change, table, table.getColumns().subList( 0, size ), sessionUid, target );
	}

	static MutationLogPlan copying(
			MutationLog log,
			MutationLog.Change change,
			TemporaryTable table,
			List<TemporaryTableColumn> keyColumns,
			@Nullable JdbcParameter sessionUid,
			EntityPersister target
	) {
		final var factory = target.getFactory();
		final var source = new NamedTableReference( table.getTableExpression(), TemporaryTable.DEFAULT_ALIAS, true );
		final var keys = new QuerySpec( false );
		keys.getFromClause().addRoot( new StandardTableGroup(
				true,
				new NavigablePath( table.getTableExpression() ),
				target,
				null,
				source,
				null,
				factory
		) );
		for ( var column : keyColumns ) {
			final var id = new ColumnReference( source, column.getColumnName(), column.getJdbcMapping() );
			keys.getSelectClause().addSqlSelection( new SqlSelectionImpl( id ) );
		}
		applyIdTableRestrictions( keys, source, table, sessionUid );
		final var copy = factory.getJdbcServices().getJdbcEnvironment().getSqlAstTranslatorFactory()
				.buildTranslator( new SqlAstTranslationRequest.QueryMutation( factory, log.append( keys, change ) ) )
				.translate( JdbcParameterBindings.NO_BINDINGS, QueryOptions.NONE );
		return new MutationLogPlan( log, change, copy );
	}

	boolean writesDirectly() {
		return copy == null;
	}

	void beforeMutation(ExecutionContext context) {
		if ( writesDirectly() ) {
			log.beginStatement( context.getSession() );
		}
	}

	void afterMutation(ExecutionContext context) {
		final var session = context.getSession();
		if ( copy != null ) {
			log.beginStatement( session );
			if ( saveIntoTemporaryTable( copy, JdbcParameterBindings.NO_BINDINGS, context ) == 0 ) {
				return;
			}
		}
		log.recordChange( change, session );
	}
}
