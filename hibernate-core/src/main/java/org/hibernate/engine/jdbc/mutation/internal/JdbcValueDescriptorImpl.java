package org.hibernate.engine.jdbc.mutation.internal;

import org.hibernate.engine.jdbc.mutation.ParameterUsage;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.sql.exec.spi.JdbcParameterBinder;
import org.hibernate.sql.ast.spi.model.ColumnValueParameter;
import org.hibernate.sql.spi.mutation.jdbc.JdbcValueDescriptor;
import org.hibernate.type.descriptor.ParameterContext;

import static java.util.Locale.ROOT;

/**
 * Standard {@link JdbcValueDescriptor} implementation
 *
 * @author Steve Ebersole
 */
public class JdbcValueDescriptorImpl implements JdbcValueDescriptor {
	private final String columnName;
	private final ParameterUsage usage;
	private final JdbcMapping jdbcMapping;
	private final int jdbcPosition;
	private final ParameterContext parameterContext;

	public JdbcValueDescriptorImpl(JdbcParameterBinder jdbcParameterBinder, int jdbcPosition) {
		this( (ColumnValueParameter) jdbcParameterBinder, jdbcPosition );
	}

	public JdbcValueDescriptorImpl(ColumnValueParameter columnValueParameter, int jdbcPosition) {
		this.columnName = columnValueParameter.getColumnReference().getColumnExpression();
		this.usage = columnValueParameter.getUsage();
		this.jdbcMapping = columnValueParameter.getJdbcMapping();
		this.jdbcPosition = jdbcPosition;
		this.parameterContext = columnValueParameter.getParameterContext();
	}

	@Override
	public String getColumnName() {
		return columnName;
	}

	@Override
	public ParameterUsage getUsage() {
		return usage;
	}

	@Override
	public int getJdbcPosition() {
		return jdbcPosition;
	}

	@Override
	public JdbcMapping getJdbcMapping() {
		return jdbcMapping;
	}

	@Override
	public ParameterContext getParameterContext() {
		return parameterContext;
	}

	@Override
	public String toString() {
		return String.format( ROOT, "JdbcValueDescriptor(%s, %s, %d)", columnName, usage, jdbcPosition );
	}
}
