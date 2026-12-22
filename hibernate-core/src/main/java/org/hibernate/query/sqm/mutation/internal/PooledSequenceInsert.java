package org.hibernate.query.sqm.mutation.internal;

import java.util.List;

import org.hibernate.generator.Generator;
import org.hibernate.id.enhanced.PooledLoOptimizer;
import org.hibernate.id.enhanced.PooledLoThreadLocalOptimizer;
import org.hibernate.id.enhanced.PooledOptimizer;
import org.hibernate.id.enhanced.SequenceStyleGenerator;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.query.sqm.BinaryArithmeticOperator;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.query.sqm.function.FunctionRenderer;
import org.hibernate.query.sqm.function.SelfRenderingAggregateFunctionSqlAstExpression;
import org.hibernate.query.sqm.tree.spi.insert.SqmInsertSelectStatement;
import org.hibernate.query.sqm.tree.spi.insert.SqmInsertStatement;
import org.hibernate.query.sqm.tree.spi.select.SqmQuerySpec;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.query.expression.BinaryArithmeticExpression;
import org.hibernate.sql.ast.spi.query.expression.CaseSearchedExpression;
import org.hibernate.sql.ast.spi.query.expression.Over;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingSqlFragmentExpression;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.results.internal.SqlSelectionImpl;

/// Allocate a sequence value per block of rows in an insert-select.
public final class PooledSequenceInsert {
	private PooledSequenceInsert() {
	}

	public static boolean supportsAllocation(Generator generator) {
		return generator instanceof SequenceStyleGenerator sequence
				&& sequence.supportsBulkInsertionIdentifierGeneration()
				&& ( sequence.getOptimizer() instanceof PooledOptimizer
					|| sequence.getOptimizer() instanceof PooledLoOptimizer
					|| sequence.getOptimizer() instanceof PooledLoThreadLocalOptimizer );
	}

	/// Row numbers must start at one and be unique across the whole source.
	public static boolean canNumberRows(SqmInsertStatement<?> statement) {
		return statement instanceof SqmInsertSelectStatement<?> insert
				&& insert.getCteStatements().isEmpty()
				&& insert.getSelectQueryPart() instanceof SqmQuerySpec<?> query
				&& !query.isDistinct() && query.getOffsetExpression() == null
				&& query.getFetchExpression() == null;
	}

	public static boolean canUseWindow(EntityPersister target, SqmInsertStatement<?> statement) {
		return !target.hasMultipleTables() && statement.getConflictClause() == null
				&& target.getSoftDeleteMapping() == null
				&& target.getFactory().getJdbcServices().getDialect().getSequenceSupport()
						.supportsNextValueInWindowFunction()
				&& supportsAllocation( target.getGenerator() )
				&& canNumberRows( statement );
	}

	/// The initial high value reserves just one id. Use a scalar subquery
	/// for the second allocation since two references to NEXT VALUE FOR
	/// in the same row may otherwise return the same value.
	public static String nextValue(SequenceStyleGenerator generator, String fragment) {
		if ( generator.getOptimizer() instanceof PooledOptimizer ) {
			final int initial = generator.getDatabaseStructure().getInitialValue();
			return "coalesce(nullif(" + fragment + "," + initial + "),(select " + fragment + "))";
		}
		return fragment;
	}

	/// The inner query has a row number in place of the generated identifier.
	/// In each partition only the first row requests a sequence value. MAX
	/// distributes that one non-null value to all the rows in the partition.
	public static void applyWindow(
			InsertSelectStatement insert,
			EntityPersister target,
			NavigablePath path
	) {
		final var factory = target.getFactory();
		final var generator = (SequenceStyleGenerator) target.getGenerator();
		final var optimizer = generator.getOptimizer();
		final var query = SqmInsertStrategyHelper.wrapSelection(
				insert.getSourceSelectStatement(),
				path,
				insert.getTargetColumns(),
				factory
		);
		final var selections = query.getSelectClause().getSqlSelections();
		final int last = selections.size() - 1;
		final var row = selections.get( last ).getExpression();
		final var type = factory.getTypeConfiguration().getBasicTypeForJavaType( Long.class );
		final var index = new BinaryArithmeticExpression(
				row,
				BinaryArithmeticOperator.SUBTRACT,
				new QueryLiteral<>( 1L, type ),
				type
		);
		final var offset = new BinaryArithmeticExpression(
				index,
				BinaryArithmeticOperator.MODULO,
				new QueryLiteral<>( (long) optimizer.getIncrementSize(), type ),
				type
		);
		final var firstRow = new BinaryArithmeticExpression( row, BinaryArithmeticOperator.SUBTRACT, offset, type );
		final var fragment = generator.determineBulkInsertionIdentifierGenerationSelectFragment(
				factory.getSqlStringGenerationContext()
		);
		final var allocation = new CaseSearchedExpression( type );
		allocation.when(
				new ComparisonPredicate( offset, ComparisonOperator.EQUAL, new QueryLiteral<>( 0L, type ) ),
				new SelfRenderingSqlFragmentExpression( nextValue( generator, fragment ), type )
		);
		final var max = new SelfRenderingAggregateFunctionSqlAstExpression<>(
				"max",
				(FunctionRenderer) factory.getQueryEngine().getSqmFunctionRegistry().findFunctionDescriptor( "max" ),
				List.of( allocation ),
				null,
				type,
				type
		);
		final var block = new Over<>( max, List.of( firstRow ), List.of() );
		final var id = new BinaryArithmeticExpression(
				optimizer.createLowValueExpression( block, factory ),
				BinaryArithmeticOperator.ADD,
				offset,
				type
		);
		selections.set( last, new SqlSelectionImpl( id ) );
		insert.setSourceSelectStatement( query );
	}
}
