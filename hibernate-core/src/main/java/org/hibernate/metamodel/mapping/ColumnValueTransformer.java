package org.hibernate.metamodel.mapping;

import java.util.List;

import jakarta.annotation.Nullable;

import org.hibernate.Incubating;
import org.hibernate.SPI;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;

import static org.hibernate.SPI.Role.IMPLEMENT;
import static org.hibernate.SPI.Role.SUPPLY;
import static org.hibernate.SPI.Role.USE;

/// Transforms the value of a column when it is read or written.
/// Implement [SqlColumnValueTransformer] for transformations expressed in SQL,
/// or [OpaqueColumnValueTransformer] when the logical value is opaque to SQL.
/// Either kind of transformer may customize [equality comparisons][#getEqualityComparison]
/// and [write additional columns][#getAdditionalWrites].
///
/// @since 8.1
@Incubating(since = "8.1")
@SPI({ USE, SUPPLY })
public sealed interface ColumnValueTransformer extends ColumnValueTransformerFactory
		permits SqlColumnValueTransformer, OpaqueColumnValueTransformer {
	/// By default the same transformer is used by every session factory.
	@Override
	default ColumnValueTransformer forSessionFactory(SessionFactoryImplementor factory) {
		return this;
	}

	/// An alternative to comparing the logical value of the column for
	/// equality, inequality, distinctness, or membership in a list.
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
