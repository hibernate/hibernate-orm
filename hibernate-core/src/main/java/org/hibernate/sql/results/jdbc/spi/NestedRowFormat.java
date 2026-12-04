package org.hibernate.sql.results.jdbc.spi;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

import jakarta.annotation.Nullable;
import org.hibernate.Incubating;
import org.hibernate.dialect.Dialect;
import org.hibernate.sql.ast.spi.creation.SqlAstCreationState;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.select.SortSpecification;

/**
 * How the rows of a collection fetched {@linkplain org.hibernate.FetchMethod#NESTED nested}
 * are aggregated into a single value of the row of the owner, and read back.
 * <p>
 * The format renders the aggregate of the values of each row, and presents the aggregated
 * value as a {@link ResultSet} of the rows, from which the
 * {@linkplain org.hibernate.type.descriptor.ValueExtractor extractor} of each selection
 * reads its column, just as it reads a column of the result set of the query. A format
 * supports a column only if it can be read back using the JDBC getter the extractor calls,
 * with the result the JDBC driver would have returned.
 *
 * @see Dialect#getNestedRowFormat()
 *
 * @since 8.1
 */
@Incubating(since = "8.1")
public interface NestedRowFormat {

	/**
	 * Can a column of the given {@linkplain org.hibernate.type.SqlTypes SQL type} be
	 * aggregated and read back?
	 */
	boolean supportsSqlType(int sqlTypeCode);

	/**
	 * The aggregate of the given values of a row, ordered by the given sort specifications,
	 * or {@code null} if it can't be rendered, in which case the collection is fetched using
	 * a secondary select.
	 *
	 * @param row the values of a row, each of a supported SQL type
	 * @param orderBy the order of the rows, possibly empty
	 */
	@Nullable Aggregate aggregate(
			List<Expression> row,
			List<SortSpecification> orderBy,
			SqlAstCreationState creationState);

	/**
	 * The aggregate of the rows of a nested collection.
	 */
	@Incubating(since = "8.1")
	interface Aggregate {
		/**
		 * The expression aggregating the rows, which is the projection of the subquery. Its
		 * {@linkplain Expression#getExpressionType() type} reads the aggregated value from the
		 * result set of the query. An empty collection may be aggregated as {@code null}.
		 */
		Expression expression();

		/**
		 * The rows of an aggregated value which isn't {@code null}.
		 *
		 * @param value the value read by the type of the {@linkplain #expression() expression}
		 * @param columnTypes the {@linkplain org.hibernate.type.descriptor.jdbc.JdbcType#getJdbcTypeCode()
		 *                    JDBC type} of each column of a row
		 */
		ResultSet rows(Object value, int[] columnTypes, Dialect dialect) throws SQLException;
	}
}
