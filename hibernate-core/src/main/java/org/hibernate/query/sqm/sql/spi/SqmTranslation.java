package org.hibernate.query.sqm.sql.spi;

import java.util.List;
import java.util.Map;

import org.hibernate.metamodel.mapping.MappingModelExpressible;
import org.hibernate.query.sqm.tree.spi.expression.SqmParameter;
import org.hibernate.sql.ast.spi.creation.FromClauseAccess;
import org.hibernate.sql.ast.spi.creation.SqlExpressionResolver;
import org.hibernate.sql.ast.spi.Statement;
import org.hibernate.sql.ast.spi.query.expression.JdbcParameter;

/**
 * Information obtained from the interpretation of an SqmStatement
 *
 * @author Steve Ebersole
 */
public interface SqmTranslation<T extends Statement> {
	T getSqlAst();

	/**
	 * The pagination placement after resolving fetches and applying query transformations.
	 * <p>
	 * Query plans must omit an additional outer SQL or JDBC limit for
	 * {@link SqmPagination#MEMORY} and {@link SqmPagination#DERIVED_TABLE}.
	 * For {@code MEMORY}, the plan must also apply the requested page after
	 * assembling the results.
	 */
	default SqmPagination getPagination() {
		return SqmPagination.QUERY;
	}

	SqlExpressionResolver getSqlExpressionResolver();
	FromClauseAccess getFromClauseAccess();
	Map<SqmParameter<?>, List<List<JdbcParameter>>> getJdbcParamsBySqmParam();
	Map<SqmParameter<?>, MappingModelExpressible<?>> getSqmParameterMappingModelTypeResolutions();
}
