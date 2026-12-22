package org.hibernate.dialect.sql.ast.spi;

/// A native SQL mutation-syntax capability.
///
/// The mutation kind is supplied separately when the capability is queried.
///
/// @since 8.0
/// @author Steve Ebersole
public enum MutationSyntaxCapability {
	/// A `FROM` clause is supported by the mutation statement.
	FROM_CLAUSE,
	/// Joins are supported by the mutation statement.
	JOIN,
	/// The mutation statement must contain a `WHERE` clause.
	REQUIRES_WHERE,
	/// The mutation may appear in a data change table in the source of
	/// an INSERT SELECT (OLD TABLE for deletes, FINAL TABLE otherwise).
	CHANGE_TABLE_IN_INSERT,
	/// Project the affected rows directly into another table using OUTPUT INTO.
	OUTPUT_INTO
}
