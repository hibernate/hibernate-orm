/// Built-in SQL transformations of mapped column values.
///
/// [SqlColumnTransformer] applies the SQL templates of
/// [org.hibernate.annotations.ColumnTransformer] and builds read expressions
/// for aggregate components and table functions. [ListIndexTransformer]
/// translates between zero-based Java indices and the order column values
/// specified by [org.hibernate.annotations.ListIndexBase].
///
/// @see org.hibernate.metamodel.mapping.transform.spi.SqlColumnValueTransformer
@Internal
package org.hibernate.metamodel.mapping.transform.internal;

import org.hibernate.Internal;
