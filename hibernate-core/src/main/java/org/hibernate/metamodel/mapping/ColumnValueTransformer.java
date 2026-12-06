package org.hibernate.metamodel.mapping;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Incubating;
import org.hibernate.SPI;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.type.descriptor.WrapperOptions;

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

	/// The [index][Index] of the values of the column, if any.
	default @Nullable Index getIndex() {
		return null;
	}

	/// A column of the same table which holds an index of each value written
	/// to a transformed column, so that values may be compared for equality
	/// without reading the transformed column.
	///
	/// Wherever Hibernate writes a value to the transformed column, it also
	/// writes the [index][#of] of the value to the index column, and wherever
	/// it compares the transformed column for equality with a value, it compares
	/// the index column with the index of the value instead. Equal values must
	/// therefore have equal indexes, and an index must never be null for a value
	/// which is not null.
	@Incubating(since = "8.1")
	@SPI({ USE, IMPLEMENT, SUPPLY })
	interface Index {
		/// The name of the index column
		String getColumnName();

		/// The JDBC mapping of the index column
		JdbcMapping getJdbcMapping();

		/// The expression computing the index of the given value
		Expression of(Expression value);

		/// Whether the index of a value of the given type may be [computed][#compute]
		/// without the database, in which case the index of a parameter or literal
		/// compared with the transformed column is computed in Java and bound to a
		/// JDBC parameter, instead of being computed by the [expression][#of].
		default boolean isComputable(@Nonnull JdbcMapping type) {
			return false;
		}

		/// The index of the given value, equal to the value of the [expression][#of]
		/// computing it.
		///
		/// @param value a value of the [JDBC Java type][JdbcMapping#getJdbcJavaType]
		///              of the given type
		/// @return an instance of the Java type of the [index column mapping][#getJdbcMapping]
		///
		/// @see #isComputable(JdbcMapping)
		default @Nullable Object compute(
				@Nullable Object value,
				@Nonnull JdbcMapping type,
				@Nonnull WrapperOptions options) {
			throw new UnsupportedOperationException( "Index is not computable" );
		}
	}
}
