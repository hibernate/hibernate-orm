package org.hibernate.metamodel.mapping.transform.spi;

import java.util.List;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Incubating;
import org.hibernate.SPI;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;

import static org.hibernate.SPI.Role.IMPLEMENT;
import static org.hibernate.SPI.Role.SUPPLY;
import static org.hibernate.SPI.Role.USE;

/// Transforms the value of a column when it is read or written.
/// Implement [SqlColumnValueTransformer] for transformations expressed in SQL,
/// or [OpaqueColumnValueTransformer] when the logical value is opaque to SQL.
/// Either kind of transformer may customize [equality comparisons][#getEqualityComparison].
///
/// @since 8.1
@Incubating(since = "8.1")
@SPI({ USE, SUPPLY })
public sealed interface ColumnValueTransformer
		permits SqlColumnValueTransformer, OpaqueColumnValueTransformer {
	/// An alternative to comparing the logical value of the column for
	/// equality, inequality, distinctness, or membership in a list.
	default @Nullable Equality getEqualityComparison() {
		return null;
	}

	/// Compare the stored value, or a value in another column of the same table,
	/// with one or more representations of a logical value.
	@Incubating(since = "8.1")
	@SPI({ USE, IMPLEMENT, SUPPLY })
	@FunctionalInterface
	interface Equality {
		/// May the two untransformed columns be compared directly? This requires
		/// the same stored representation and must be symmetric. For example,
		/// an identifier and a foreign key may share a representation, whereas
		/// two encrypted columns cannot be compared by their ciphertext.
		default boolean canCompareDirectlyWith(@Nonnull Equality other) {
			return false;
		}

		/// The column to compare, given the untransformed column reference.
		default @Nonnull ColumnReference column(@Nonnull ColumnReference column) {
			return column;
		}

		/// A nonempty list of equivalent representations. Equality holds if any
		/// one matches. Each representation must preserve nulls.
		@Nonnull List<Expression> values(@Nonnull Expression value);
	}
}
