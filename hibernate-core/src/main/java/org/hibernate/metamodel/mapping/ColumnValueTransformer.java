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
/// A transformer may implement the SQL templates of
/// [org.hibernate.annotations.ColumnTransformer] or build more general
/// expressions containing JDBC parameters which bind their own values.
///
/// The [read][#read] expression applies wherever Hibernate reads the column.
/// The [write][#write] expression applies wherever Hibernate writes a value to
/// the column, including HQL `insert` and `update` statements. The JDBC type of
/// the column describes the value before it is written and after it is read.
///
/// Since a [parameterized read][#hasParameterizedRead] may introduce distinct JDBC parameters, a query
/// which groups by a transformed column, or which eliminates duplicates and
/// sorts its results, reads the column in a derived table.
///
/// @since 8.1
@Incubating(since = "8.1")
@SPI({ USE, IMPLEMENT, SUPPLY })
public interface ColumnValueTransformer extends ColumnValueTransformerFactory {
	/// By default the same transformer is used by every session factory.
	@Override
	default ColumnValueTransformer forSessionFactory(SessionFactoryImplementor factory) {
		return this;
	}

	/// The expression reading the value stored in the given column, which is
	/// rendered without any transformation.
	Expression read(ColumnReference column);

	/// Can the read expression introduce JDBC parameters? When it can, Hibernate
	/// may need to project the expression once in a derived table.
	default boolean hasParameterizedRead() {
		return true;
	}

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
	/// Equality comparisons may still use a [different column][Equality].
	@Incubating(since = "8.1")
	@SPI({ USE, IMPLEMENT, SUPPLY })
	interface Jdbc extends ColumnValueTransformer {
		/// A description of the logical value for query error messages.
		String getValueDescription();

		@Override
		default boolean hasParameterizedRead() {
			return false;
		}

		@Override
		default Expression read(ColumnReference column) {
			throw new SemanticException( "Cannot use " + getValueDescription() + " in a SQL expression" );
		}
	}

	/// An alternative to comparing the [read expression][#read] with a value
	/// for equality, inequality, distinctness, or membership in a list.
	default @Nullable Equality getEqualityComparison() {
		return null;
	}

	/// Other columns of the same table to populate whenever this column is written.
	default List<AdditionalWrite> getAdditionalWrites() {
		return List.of();
	}

	/// Compare the stored value, or a value in another column of the same table,
	/// with one or more representations of a logical value.
	@Incubating(since = "8.1")
	@SPI({ USE, IMPLEMENT, SUPPLY })
	@FunctionalInterface
	interface Equality {
		/// The column to compare, given the untransformed column reference.
		default ColumnReference column(ColumnReference column) {
			return column;
		}

		/// A nonempty list of equivalent representations. Equality holds if any
		/// one matches. Each representation must preserve nulls.
		List<Expression> values(Expression value);
	}

	/// An additional assignment computed from the original logical value.
	@Incubating(since = "8.1")
	@SPI({ USE, IMPLEMENT, SUPPLY })
	interface AdditionalWrite {
		SelectableMapping getColumn();

		Expression write(Expression value);
	}
}
