package org.hibernate.metamodel.mapping;

import java.util.List;

import jakarta.annotation.Nullable;

import org.hibernate.Incubating;
import org.hibernate.SPI;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.query.SemanticException;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;

import static org.hibernate.SPI.Role.IMPLEMENT;
import static org.hibernate.SPI.Role.SUPPLY;
import static org.hibernate.SPI.Role.USE;

/// Transforms the value of a column when it is read or written. The transformation
/// normally uses SQL expressions, but may be performed [in JDBC][Jdbc].
/// Unlike the string templates of [org.hibernate.annotations.ColumnTransformer],
/// these expressions may contain JDBC parameters, provided that the parameters
/// bind their own values.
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
	/// The transformation to use in the runtime mapping of the given factory.
	/// A transformer with factory-specific indexes may return a specialized instance.
	default ColumnValueTransformer forSessionFactory(SessionFactoryImplementor factory) {
		return this;
	}

	/// The expression reading the value stored in the given column, which is
	/// rendered without any transformation.
	Expression read(ColumnReference column);

	/// The expression writing the given value to the column.
	Expression write(Expression value);

	/// Write a value in a bulk statement when a column identifying the
	/// source row is available for correlation.
	default Expression write(Expression value, ColumnReference rowIdentifier) {
		return write( value );
	}

	/// A transformation whose logical value is available only after JDBC extraction.
	/// A direct, non-distinct projection reads the stored value. The transformation
	/// must preserve nulls so that SQL nullness predicates may test the column itself.
	/// Equality comparisons may still use an [index][Index].
	@Incubating(since = "8.1")
	@SPI({ USE, IMPLEMENT, SUPPLY })
	interface Jdbc extends ColumnValueTransformer {
		/// A description of the logical value for query error messages.
		String getValueDescription();

		@Override
		default Expression read(ColumnReference column) {
			throw new SemanticException( "Cannot use " + getValueDescription() + " in a SQL expression" );
		}
	}

	/// The [index][Index] of the values of the column, if any.
	default @Nullable Index getIndex() {
		return null;
	}

	/// All index columns to maintain on writes, including temporary
	/// columns used during a migration.
	default List<Index> getWriteIndexes() {
		final var index = getIndex();
		return index == null ? List.of() : List.of( index );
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

		/// An alternative representation to match in the same column
		/// during a migration.
		default @Nullable Index alternate() {
			return null;
		}
	}
}
