package org.hibernate.sql.spi.mutation.jdbc;

import org.hibernate.Incubating;
import org.hibernate.engine.jdbc.mutation.ParameterUsage;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.type.descriptor.ParameterContext;

/**
 * Descriptor for JDBC value within an operation.
 *
 * @implSpec Used while {@linkplain org.hibernate.engine.jdbc.mutation.JdbcValueBindings binding}
 * values to JDBC Statements
 *
 * @author Steve Ebersole
 */
public interface JdbcValueDescriptor {
	/**
	 * The name of the column this parameter "maps to"
	 */
	String getColumnName();

	/**
	 * How the parameter is used in the query
	 */
	ParameterUsage getUsage();

	/**
	 * The position within the operation, starting at 1 per JDBC
	 */
	int getJdbcPosition();

	/**
	 * The JDBC mapping (type, etc.) for the parameter
	 */
	JdbcMapping getJdbcMapping();

	/**
	 * The context of the parameter in the SQL statement
	 *
	 * @since 8.0
	 */
	@Incubating(since = "8.0")
	default ParameterContext getParameterContext() {
		return ParameterContext.OTHER;
	}

	default boolean matches(String columnName, ParameterUsage usage) {
		return getColumnName().equals( columnName )
			&& getUsage() == usage;
	}
}
