package org.hibernate.metamodel.mapping;

import org.hibernate.Incubating;
import org.hibernate.SPI;

import static org.hibernate.SPI.Role.IMPLEMENT;
import static org.hibernate.SPI.Role.SUPPLY;
import static org.hibernate.SPI.Role.USE;

/// A [ColumnValueTransformer] whose logical value is opaque to SQL.
/// The JDBC type transforms the value during binding and extraction.
/// A direct, non-distinct projection reads the stored value. The transformation
/// must preserve nulls so that SQL nullness predicates may test the column itself.
/// Equality comparisons may still use a [different column][ColumnValueTransformer.Equality].
///
/// @since 8.1
@Incubating(since = "8.1")
@SPI({ USE, IMPLEMENT, SUPPLY })
@FunctionalInterface
public non-sealed interface OpaqueColumnValueTransformer extends ColumnValueTransformer {
	/// A description of the logical value for query error messages.
	String getValueDescription();
}
