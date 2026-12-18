package org.hibernate.dialect.sql.ast.spi;

import jakarta.annotation.Nonnull;

import org.hibernate.Internal;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.query.SemanticException;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.sql.ComparisonRestriction;
import org.hibernate.sql.Restriction;
import org.hibernate.sql.ast.spi.Statement;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingSqlFragmentExpression;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.exec.spi.JdbcOperation;
import org.hibernate.sql.exec.spi.JdbcSelect;

/**
 * The final phase of query translation. Here we take the SQL AST an
 * "interpretation". For a select query, that means an instance of
 * {@link JdbcSelect}.
 *
 * @author Christian Beikov
 */
public class StandardSqlAstTranslator<T extends JdbcOperation> extends AbstractSqlAstTranslator<T> {

	public StandardSqlAstTranslator(SqlAstTranslationRequest<? extends Statement, T> request) {
		super( request );
	}

	/**
	 * An unqualified column read for a simple statement with a fixed set of
	 * parameters, for example, a version check by identifier.
	 */
	@Internal
	public static String renderColumnRead(SessionFactoryImplementor factory, SelectableMapping column) {
		if ( column.getValueTransformer() == null ) {
			return column.getSelectionExpression();
		}
		final var sql = forSimpleStatement( factory );
		sql.renderColumnRead( new ColumnReference( (String) null, column ), null );
		return sql.sqlFragment( column );
	}

	/**
	 * A key comparison for a simple statement. The enclosing statement
	 * allocates the parameter marker in the order it renders restrictions.
	 */
	@Internal
	public static @Nonnull Restriction identifierRestriction(
			@Nonnull SessionFactoryImplementor factory,
			@Nonnull SelectableMapping column
	) {
		if ( column.getValueTransformer() == null ) {
			return new ComparisonRestriction( column.getSelectionExpression() );
		}
		return (buffer, context) -> {
			final var sql = forSimpleStatement( factory );
			final var mapping = column.getJdbcMapping();
			final var marker = mapping.getJdbcType().wrapWriteExpression(
					context.makeParameterMarker(),
					column.toSize(),
					factory.getJdbcServices().getDialect()
			);
			sql.visitRelationalPredicate( new ComparisonPredicate(
					new ColumnReference( (String) null, column ),
					ComparisonOperator.EQUAL,
					new SelfRenderingSqlFragmentExpression( marker, mapping )
			) );
			buffer.append( sql.sqlFragment( column ) );
		};
	}

	private static StandardSqlAstTranslator<JdbcSelect> forSimpleStatement(SessionFactoryImplementor factory) {
		return new StandardSqlAstTranslator<>(
				new SqlAstTranslationRequest.Select( factory, new SelectStatement( new QuerySpec( true ) ) )
		);
	}

	private String sqlFragment(SelectableMapping column) {
		if ( !getParameterBinders().isEmpty() ) {
			throw new SemanticException( "Transforming column '" + column.getSelectionExpression()
					+ "' in a simple statement cannot introduce JDBC parameters" );
		}
		return getSql();
	}
}
