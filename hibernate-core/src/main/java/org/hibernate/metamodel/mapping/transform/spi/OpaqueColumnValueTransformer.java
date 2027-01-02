package org.hibernate.metamodel.mapping.transform.spi;

import java.util.List;

import jakarta.annotation.Nonnull;

import org.hibernate.Incubating;
import org.hibernate.SPI;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.sql.ast.spi.query.expression.Expression;

import static org.hibernate.SPI.Role.IMPLEMENT;
import static org.hibernate.SPI.Role.SUPPLY;
import static org.hibernate.SPI.Role.USE;

/// A [ColumnValueTransformer] whose logical value is opaque to SQL.
/// The JDBC type transforms the value during binding and extraction.
/// A direct, non-distinct projection reads the stored value, and so does the
/// selection of an entity to which the column belongs. The transformation must
/// preserve nulls so that SQL nullness predicates may test the column itself.
/// Equality comparisons may still use a [different column][ColumnValueTransformer.Equality].
///
/// @since 8.1
@Incubating(since = "8.1")
@SPI({ USE, IMPLEMENT, SUPPLY })
@FunctionalInterface
public non-sealed interface OpaqueColumnValueTransformer extends ColumnValueTransformer {
	/// A description of the logical value for query error messages.
	@Nonnull String getValueDescription();

	/// Other columns of the same table to populate when binding this value
	/// for an insert or update.
	default @Nonnull List<AdditionalWrite> getAdditionalWrites() {
		return List.of();
	}

	/// An additional assignment computed from the original logical value.
	@Incubating(since = "8.1")
	@SPI({ USE, IMPLEMENT, SUPPLY })
	interface AdditionalWrite {
		@Nonnull SelectableMapping getColumn();

		@Nonnull Expression write(@Nonnull Expression value);
	}
}
