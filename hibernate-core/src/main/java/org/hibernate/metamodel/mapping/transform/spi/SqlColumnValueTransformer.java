package org.hibernate.metamodel.mapping.transform.spi;

import jakarta.annotation.Nonnull;

import org.hibernate.Incubating;
import org.hibernate.SPI;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;

import static org.hibernate.SPI.Role.IMPLEMENT;
import static org.hibernate.SPI.Role.SUPPLY;
import static org.hibernate.SPI.Role.USE;

/// A [ColumnValueTransformer] which transforms values using SQL expressions.
/// A transformer may implement the SQL templates of
/// [org.hibernate.annotations.ColumnTransformer] or build more general
/// expressions containing JDBC parameters which bind their own values.
///
/// The [read][#read] expression produces the logical value of the column.
/// An [equality comparison][#getEqualityComparison] may instead use its stored value.
/// The [write][#write(Expression)] expression applies to both entity mutations
/// and bulk assignments in HQL. The JDBC type of the column describes
/// the value before it is written and after it is read.
///
/// Since a [parameterized read][#hasParameterizedRead] may introduce distinct
/// JDBC parameters, a query which groups by a transformed column, or which
/// eliminates duplicates and sorts its results, reads the column in a derived table.
///
/// @since 8.1
@Incubating(since = "8.1")
@SPI({ USE, IMPLEMENT, SUPPLY })
public non-sealed interface SqlColumnValueTransformer extends ColumnValueTransformer {
	/// The expression reading the value stored in the given column, which is
	/// rendered without any transformation.
	@Nonnull Expression read(@Nonnull ColumnReference column);

	/// Can the read expression introduce JDBC parameters? When it can, Hibernate
	/// may need to project the expression once in a derived table.
	default boolean hasParameterizedRead() {
		return true;
	}

	/// Whether [#write(Expression)] can change the supplied value. If it can,
	/// the length of the stored value need not be the length of the input.
	default boolean hasWriteTransformation() {
		return true;
	}

	/// The expression writing the given value to the column. A bound parameter
	/// is wrapped by its JDBC type when rendered. Return the value unchanged
	/// if no transformation is needed.
	@Nonnull Expression write(@Nonnull Expression value);
}
