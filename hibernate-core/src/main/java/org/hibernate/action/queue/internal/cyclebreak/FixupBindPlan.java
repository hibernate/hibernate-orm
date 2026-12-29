package org.hibernate.action.queue.internal.cyclebreak;

import org.hibernate.action.queue.spi.plan.FlushOperation;

import org.hibernate.action.queue.spi.bind.BindPlan;
import org.hibernate.action.queue.spi.bind.JdbcValueBindings;
import org.hibernate.action.queue.spi.bind.OperationResultChecker;
import org.hibernate.action.queue.spi.meta.EntityTableDescriptor;
import org.hibernate.action.queue.spi.plan.FlushOperation;
import org.hibernate.engine.jdbc.mutation.ParameterUsage;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.persister.entity.EntityPersister;

import java.sql.PreparedStatement;
import java.util.Map;

/// @author Steve Ebersole
public class FixupBindPlan implements BindPlan, OperationResultChecker {
	private final EntityTableDescriptor tableDescriptor;
	private final EntityPersister entityPersister;
	private final Object identifier;
	private final Map<String,Object> intendedValues;

	public FixupBindPlan(
			EntityTableDescriptor tableDescriptor,
			EntityPersister entityPersister,
			Object identifier,
			Map<String, Object> intendedValues) {
		this.tableDescriptor = tableDescriptor;
		this.entityPersister = entityPersister;
		this.identifier = identifier;
		this.intendedValues = intendedValues;
	}

	@Override
	public void bindValues(
			JdbcValueBindings valueBindings,
			FlushOperation flushOperation,
			SharedSessionContractImplementor session) {
		// SET fk columns
		for (var e : intendedValues.entrySet()) {
			valueBindings.bindValue(
					e.getValue(),
					e.getKey(),
					ParameterUsage.SET
			);
		}

		// WHERE key columns, which the updated table might not name in the same way as the entity's identifier mapping
		final var keyDescriptor = tableDescriptor.keyDescriptor();
		entityPersister.getIdentifierMapping().breakDownJdbcValues(
				identifier,
				(valueIndex, value, jdbcValueMapping) -> {
					valueBindings.bindValue(
							value,
							keyDescriptor.getSelectable( valueIndex ).getSelectionExpression(),
							ParameterUsage.RESTRICT
					);
				},
				session
		);
	}

	@Override
	public boolean checkResult(int affectedRowCount, PreparedStatement statement, int batchPosition, String sqlString, SessionFactoryImplementor f) {
		// technically we could make sure 1 row was affected...
		return true;
	}
}
