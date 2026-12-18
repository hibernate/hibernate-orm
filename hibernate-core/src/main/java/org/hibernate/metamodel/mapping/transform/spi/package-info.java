/// Contracts for transforming a column value between its logical and stored forms.
///
/// Register a shared [ColumnValueTransformer] using [Column#setValueTransformer],
/// or supply a [ColumnValueTransformerFactory] using [Column#setValueTransformerFactory]
/// when the transformation depends on the session factory. The runtime mapping
/// exposes the result via [SelectableMapping#getValueTransformer].
///
/// - A [SqlColumnValueTransformer] builds SQL expressions for reads and writes.
/// - An [OpaqueColumnValueTransformer] leaves conversion to the JDBC type and
///   may specify [additional writes][OpaqueColumnValueTransformer.AdditionalWrite].
///
/// Both kinds may customize [equality comparisons][ColumnValueTransformer.Equality].
///
/// @since 8.1
package org.hibernate.metamodel.mapping.transform.spi;

import org.hibernate.mapping.Column;
import org.hibernate.metamodel.mapping.SelectableMapping;
