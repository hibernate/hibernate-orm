package org.hibernate.query.sqm.mutation.internal;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.dialect.function.spi.WindowFunctionSupport;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.query.SortDirection;
import org.hibernate.query.sqm.function.SelfRenderingWindowFunctionSqlAstExpression;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.Over;
import org.hibernate.sql.ast.spi.query.expression.SqlSelectionExpression;
import org.hibernate.sql.ast.spi.query.from.QueryPartTableGroup;
import org.hibernate.sql.ast.spi.query.select.QueryPart;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.ast.spi.query.select.SortSpecification;
import org.hibernate.sql.ast.spi.query.select.SqlSelection;
import org.hibernate.type.BasicType;

import static java.util.Collections.emptyList;

/**
 * @author Christian Beikov
 */
public final class SqmInsertStrategyHelper {

	private SqmInsertStrategyHelper() {
	}

	/**
	 * Creates a row numbering expression, that can be added to the select clause of the query spec.
	 */
	public static Expression createRowNumberingExpression(
			QuerySpec querySpec,
			SessionFactoryImplementor sessionFactory) {
		final BasicType<Integer> resultType = sessionFactory.getTypeConfiguration()
				.getBasicTypeForJavaType( Integer.class );
		final Expression functionExpression;
		final List<SortSpecification> orderList;
		if ( querySpec.getSelectClause().isDistinct() ) {
			assert sessionFactory.getJdbcServices().getDialect().getWindowFunctionSupport()
					.supports( WindowFunctionSupport.Feature.WINDOW_FUNCTIONS );
			functionExpression = new SelfRenderingWindowFunctionSqlAstExpression<>(
					"dense_rank",
					(appender, args, returnType, walker) -> appender.appendSql( "dense_rank()" ),
					emptyList(),
					null,
					null,
					null,
					resultType,
					resultType
			);
			final List<SortSpecification> sortSpecifications = querySpec.getSortSpecifications();
			final List<SqlSelection> sqlSelections = querySpec.getSelectClause().getSqlSelections();
			if ( sortSpecifications == null ) {
				orderList = new ArrayList<>( sqlSelections.size() );
			}
			else {
				orderList = new ArrayList<>( sortSpecifications.size() + sqlSelections.size() );
				orderList.addAll( sortSpecifications );
			}
			for ( SqlSelection sqlSelection : sqlSelections ) {
				if ( containsSelectionExpression( orderList, sqlSelection ) ) {
					continue;
				}
				orderList.add( new SortSpecification( sqlSelection.getExpression(), SortDirection.ASCENDING ) );
			}
		}
		else {
			functionExpression = new SelfRenderingWindowFunctionSqlAstExpression<>(
					"row_number",
					(appender, args, returnType, walker) -> appender.appendSql( "row_number()" ),
					emptyList(),
					null,
					null,
					null,
					resultType,
					resultType
			);
			orderList = emptyList();
		}
		return new Over<>( functionExpression, emptyList(), orderList );
	}

	/// Expose the selections of an insert source as columns of a derived
	/// table. This lets us number the result of a set operation or use
	/// row numbers from the source in a second window function.
	public static QuerySpec wrapSelection(
			QueryPart source,
			NavigablePath path,
			List<ColumnReference> columns,
			SessionFactoryImplementor factory
	) {
		final int size = source.getFirstQuerySpec().getSelectClause().getSqlSelections().size();
		final var names = new ArrayList<String>( size );
		final var query = new QuerySpec( true );
		for ( int i = 0; i < size; i++ ) {
			final String name = "c" + i;
			names.add( name );
			final var column = new ColumnReference( "src", name, false, null, columns.get( i ).getJdbcMapping() );
			query.getSelectClause().addSqlSelection( column );
		}
		query.getFromClause().addRoot( new QueryPartTableGroup(
				path,
				null,
				new SelectStatement( source ),
				"src",
				names,
				false,
				true,
				factory
		) );
		return query;
	}

	private static boolean containsSelectionExpression(List<SortSpecification> orderList, SqlSelection sqlSelection) {
		final Expression expression = sqlSelection.getExpression();
		for ( SortSpecification sortSpecification : orderList ) {
			final Expression sortExpression = sortSpecification.getSortExpression();
			if ( sortExpression == expression
				|| sortExpression instanceof SqlSelectionExpression sqlSelectionExpression
						&& sqlSelectionExpression.getSelection() == sqlSelection ) {
				return true;
			}
		}
		return false;
	}
}
