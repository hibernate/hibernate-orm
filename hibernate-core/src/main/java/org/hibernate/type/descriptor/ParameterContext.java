package org.hibernate.type.descriptor;

import java.sql.PreparedStatement;

import org.hibernate.Incubating;
import org.hibernate.SPI;

import static org.hibernate.SPI.Role.SUPPLY;
import static org.hibernate.SPI.Role.USE;

/// Describes the context of a parameter in a SQL statement, which a [ValueBinder]
/// may take into account to choose how to bind a value.
///
/// @see ValueBinder#bind(PreparedStatement, Object, int, WrapperOptions, ParameterContext)
/// @since 8.0
@Incubating(since = "8.0")
@SPI({ USE, SUPPLY })
public enum ParameterContext {
	/// The parameter is directly the value of a column, i.e. the parameter marker is,
	/// without any surrounding expression, an element of the `values` clause of an
	/// `insert` statement or the right hand side of an assignment in the `set` clause
	/// of an `update` statement, like in `insert into t (c) values (?)` or
	/// `update t set c=?`.
	DIRECT_COLUMN_VALUE,
	/// The parameter occurs in the SQL query of a cursor declared in a procedural block.
	CURSOR_QUERY,
	/// The parameter is used in any other or an unknown context.
	OTHER
}
