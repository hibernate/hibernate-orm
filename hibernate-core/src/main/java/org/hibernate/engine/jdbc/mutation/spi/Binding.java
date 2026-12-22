package org.hibernate.engine.jdbc.mutation.spi;

import java.sql.PreparedStatement;
import java.sql.SQLException;

import org.hibernate.Internal;
import org.hibernate.action.queue.spi.bind.DelayedValueAccess;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.sql.spi.mutation.jdbc.JdbcValueDescriptor;
import org.hibernate.type.descriptor.ValueBinder;

/**
 * Binding of a {@linkplain #getValue() value} for a {@link java.sql.PreparedStatement} parameter
 * by {@linkplain #getPosition() position}.
 *
 * @author Steve Ebersole
 */
public class Binding {
	private final String columnName;
	private Object value;
	private final JdbcValueDescriptor valueDescriptor;

	public Binding(String columnName, Object value, JdbcValueDescriptor valueDescriptor) {
		this.columnName = columnName;
		this.value = value;
		this.valueDescriptor = valueDescriptor;
	}

	/**
	 * The name of the column to which this value is "bound"
	 */
	public String getColumnName() {
		return columnName;
	}

	/**
	 * The value to be bound to the parameter
	 */
	public Object getValue() {
		return value;
	}

	public void setValue(Object newValue) {
		this.value = newValue;
	}

	public JdbcValueDescriptor getValueDescriptor() {
		return valueDescriptor;
	}

	/**
	 * The binder to be used in binding this value
	 */
	@SuppressWarnings("unchecked")
	public <T> ValueBinder<T> getValueBinder() {
		return getValueDescriptor().getJdbcMapping().getJdbcValueBinder();
	}

	/**
	 * The JDBC parameter position
	 */
	public int getPosition() {
		return getValueDescriptor().getJdbcPosition();
	}

	/**
	 * Bind this value at its position in a row after the given parameter offset.
	 */
	@Internal
	public void bind(PreparedStatement statement, int offset, SharedSessionContractImplementor session) {
		final int position = offset + getPosition();
		try {
			// Cycle breaking and generated identifiers can delay a value until execution.
			final Object value = getValue();
			getValueBinder().bind(
					statement,
					value instanceof DelayedValueAccess handle ? handle.get() : value,
					position,
					session,
					getValueDescriptor().getParameterContext()
			);
		}
		catch (SQLException e) {
			throw session.getJdbcServices().getSqlExceptionHelper().convert(
					e,
					"Unable to bind parameter #" + position + " - " + getValue()
			);
		}
	}

	@Override
	public int hashCode() {
		return getPosition();
	}

	@Override
	public boolean equals(Object o) {
		if ( this == o ) {
			return true;
		}
		if ( o == null || getClass() != o.getClass() ) {
			return false;
		}
		final Binding other = (Binding) o;
		return getPosition() == other.getPosition();
	}

	@Override
	public String toString() {
		return "Binding(" + columnName + ")";
	}
}
