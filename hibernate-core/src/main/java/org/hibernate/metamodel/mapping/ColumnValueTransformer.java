package org.hibernate.metamodel.mapping;

import org.hibernate.Incubating;
import org.hibernate.SPI;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;

import static org.hibernate.SPI.Role.IMPLEMENT;
import static org.hibernate.SPI.Role.SUPPLY;
import static org.hibernate.SPI.Role.USE;

/// Transforms the value of a column using SQL expressions whenever the column
/// is read or written. Unlike the string templates of
/// [org.hibernate.annotations.ColumnTransformer], these expressions may contain
/// JDBC parameters, provided that the parameters bind their own values.
///
/// The [read][#read] expression applies wherever Hibernate reads the column.
/// The [write][#write] expression applies wherever Hibernate writes a value to
/// the column, including HQL `insert` and `update` statements. The JDBC type of
/// the column describes the value before it is written and after it is read.
///
/// Since each read expression may contain distinct JDBC parameters, a query
/// which groups by a transformed column, or which eliminates duplicates and
/// sorts its results, reads the column in a derived table.
///
/// @since 8.1
@Incubating(since = "8.1")
@SPI({ USE, IMPLEMENT, SUPPLY })
public interface ColumnValueTransformer {
	/// The expression reading the value stored in the given column, which is
	/// rendered without any transformation.
	Expression read(ColumnReference column);

	/// The expression writing the given value to the column.
	Expression write(Expression value);
}
