package org.hibernate.dialect.sql.ast.internal;

import org.hibernate.dialect.DatabaseVersion;
import org.hibernate.dialect.sql.ast.spi.DB2SqlAstTranslator;
import org.hibernate.dialect.sql.ast.spi.DerivedTableRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.PaginationRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.ReturningRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.StandardDerivedTableRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.StandardPaginationRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.StandardReturningRenderingSupport;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.JdbcMappingContainer;
import org.hibernate.query.common.FetchClauseType;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.sql.ast.spi.Statement;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingExpression;
import org.hibernate.sql.ast.spi.query.select.QueryPart;
import org.hibernate.sql.ast.spi.translation.SqlAstNodeRenderingMode;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.exec.spi.JdbcOperation;
import org.hibernate.sql.spi.SqlAppender;

import static org.hibernate.dialect.DB2zDialect.DB2_LUW_VERSION;

/**
 * A SQL AST translator for DB2z.
 *
 * @author Christian Beikov
 */
public class DB2zSqlAstTranslator<T extends JdbcOperation> extends DB2SqlAstTranslator<T> {

	public DB2zSqlAstTranslator(SqlAstTranslationRequest<? extends Statement, T> request, DatabaseVersion version) {
		super( request );
	}

	@Override
	protected void renderComparison(Expression lhs, ComparisonOperator operator, Expression rhs) {
		// Supported at least since DB2 z/OS 9.0
		renderComparisonStandard( lhs, operator, rhs );
	}

	@Override
	protected PaginationRenderingSupport getPaginationRenderingSupport() {
		final var standard = super.getPaginationRenderingSupport();
		// Db2 for z/OS permits OFFSET only on the outermost fullselect.
		return request -> !isOutermost( request.queryPart() ) && request.hasOffset()
				? StandardPaginationRenderingSupport.WINDOW.determinePlan( request )
				: standard.determinePlan( request );
	}

	@Override
	protected void emulateFetchOffsetWithWindowFunctions(
			QueryPart queryPart,
			Expression offsetExpression,
			Expression fetchExpression,
			FetchClauseType fetchClauseType,
			boolean emulateFetchClause) {
		// The row-number upper bound adds offset and fetch. Db2 for z/OS does not
		// allow both operands of that addition to be untyped parameter markers.
		final var fetch = !isOutermost( queryPart ) && emulateFetchClause
				&& offsetExpression != null && fetchExpression != null
				? new TypedWindowFetch( fetchExpression )
				: fetchExpression;
		super.emulateFetchOffsetWithWindowFunctions(
				queryPart,
				offsetExpression,
				fetch,
				fetchClauseType,
				emulateFetchClause
		);
	}

	private boolean isOutermost(QueryPart queryPart) {
		return queryPart.isRoot() && getCurrentStatement() == getStatement();
	}

	private record TypedWindowFetch(Expression expression) implements SelfRenderingExpression {
		@Override
		public JdbcMappingContainer getExpressionType() {
			return expression.getExpressionType();
		}

		@Override
		public void renderToSql(
				SqlAppender sqlAppender,
				SqlAstTranslator<?> walker,
				SessionFactoryImplementor sessionFactory) {
			walker.render( expression, SqlAstNodeRenderingMode.NO_UNTYPED );
		}
	}

	@Override
	protected DerivedTableRenderingSupport getDerivedTableRenderingSupport() {
		return StandardDerivedTableRenderingSupport.DB2_ZOS;
	}

	@Override
	protected ReturningRenderingSupport getReturningRenderingSupport() {
		return StandardReturningRenderingSupport.DB2_ZOS;
	}

	@Override
	protected boolean preferUnionQueryForTupleInListPredicate() {
		// DB2 z/OS can't use an index when rendering a union query
		return false;
	}

	@Override
	public DatabaseVersion getDB2Version() {
		return DB2_LUW_VERSION;
	}
}
