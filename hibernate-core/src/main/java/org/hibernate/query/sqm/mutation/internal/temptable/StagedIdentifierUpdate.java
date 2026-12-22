package org.hibernate.query.sqm.mutation.internal.temptable;

import java.util.Iterator;
import java.util.List;
import java.util.function.Function;

import jakarta.annotation.Nullable;

import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;
import org.hibernate.dialect.temptable.internal.TemporaryTableColumn;
import org.hibernate.metamodel.mapping.BasicEntityIdentifierMapping;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.update.Assignment;
import org.hibernate.sql.ast.spi.query.update.UpdateStatement;
import org.hibernate.sql.exec.internal.JdbcParameterBindingImpl;
import org.hibernate.sql.exec.internal.JdbcParameterBindingsImpl;
import org.hibernate.sql.exec.internal.SqlTypedMappingJdbcParameter;
import org.hibernate.sql.exec.spi.ExecutionContext;
import org.hibernate.sql.exec.spi.JdbcOperationQueryMutation;

/// Associate generated keys with their original staging rows, even when
/// the row numbers have gaps or the generated keys are out of order.
final class StagedIdentifierUpdate {
	private final String tableName;
	private final SqlTypedMappingJdbcParameter idParameter;
	private final SqlTypedMappingJdbcParameter rowParameter;
	private final JdbcOperationQueryMutation update;

	StagedIdentifierUpdate(
			NamedTableReference table,
			BasicEntityIdentifierMapping id,
			TemporaryTableColumn row,
			@Nullable JdbcParameter sessionUid,
			ExecutionContext context
	) {
		tableName = table.getTableExpression();
		idParameter = new SqlTypedMappingJdbcParameter( id );
		rowParameter = new SqlTypedMappingJdbcParameter( row );
		final var sessionRestriction = sessionUid == null ? null : new ComparisonPredicate(
				column( row.getContainingTable().getSessionUidColumn() ),
				ComparisonOperator.EQUAL,
				sessionUid
		);
		final var statement = new UpdateStatement(
				table,
				List.of( new Assignment( new ColumnReference( (String) null, id ), idParameter ) ),
				Predicate.combinePredicates(
						new ComparisonPredicate( column( row ), ComparisonOperator.EQUAL, rowParameter ),
						sessionRestriction
				)
		);
		final var factory = context.getSession().getFactory();
		update = factory.getJdbcServices().getJdbcEnvironment().getSqlAstTranslatorFactory()
				.buildTranslator( new SqlAstTranslationRequest.QueryMutation( factory, statement ) )
				.translate( null, context.getQueryOptions() );
	}

	JdbcOperationQueryMutation singleRowUpdate() {
		return update;
	}

	void execute(
			int count,
			Iterator<?> rowNumbers,
			Function<Object, Object> generate,
			ExecutionContext context
	) {
		context.getSession().getJdbcServices().getJdbcMutationExecutor().executeBatch(
				update,
				tableName,
				count,
				() -> {
					final var number = rowNumbers.next();
					final var id = generate.apply( number );
					final var bindings = new JdbcParameterBindingsImpl( 2 );
					bindings.addBinding( rowParameter, new JdbcParameterBindingImpl( rowParameter.getJdbcMapping(), number ) );
					bindings.addBinding( idParameter, new JdbcParameterBindingImpl( idParameter.getJdbcMapping(), id ) );
					return bindings;
				},
				context
		);
	}

	private static ColumnReference column(TemporaryTableColumn column) {
		return new ColumnReference( (String) null, column.getColumnName(), false, null, column.getJdbcMapping() );
	}
}
