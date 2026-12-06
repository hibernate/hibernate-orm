package org.hibernate.action.queue.internal.decompose.entity;


import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.action.queue.spi.bind.BindPlan;
import org.hibernate.action.queue.spi.bind.Checkers;
import org.hibernate.action.queue.spi.bind.JdbcValueBindings;
import org.hibernate.action.queue.spi.bind.OperationResultChecker;
import org.hibernate.action.queue.spi.meta.EntityTableDescriptor;
import org.hibernate.action.queue.spi.plan.FlushOperation;
import org.hibernate.engine.jdbc.mutation.ParameterUsage;
import org.hibernate.engine.internal.TenantIdHelper;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.entity.mutation.RowLocation;

import java.sql.PreparedStatement;
import java.sql.SQLException;

/// @author Steve Ebersole
public class ForceVersionBindPlan implements BindPlan, OperationResultChecker {
	private final EntityTableDescriptor tableDescriptor;
	private final EntityPersister persister;
	private final Object entity;
	private final Object entityId;
	private final @Nonnull RowLocation rowLocation;
	private final Object oldVersion;
	private final Object newVersion;

	public ForceVersionBindPlan(
			EntityTableDescriptor tableDescriptor,
			EntityPersister persister,
			Object entity,
			Object entityId,
			@Nonnull RowLocation rowLocation,
			Object oldVersion,
			Object newVersion) {
		this.tableDescriptor = tableDescriptor;
		this.persister = persister;
		this.entity = entity;
		this.entityId = entityId;
		this.rowLocation = rowLocation;
		this.oldVersion = oldVersion;
		this.newVersion = newVersion;
	}

	@Override
	public @Nullable Object getEntityId() {
		return entityId;
	}

	@Override
	public @Nullable Object getEntityInstance() {
		return entity;
	}

	@Override
	public void bindValues(
			JdbcValueBindings jdbcValueBindings,
			FlushOperation flushOperation,
			SharedSessionContractImplementor session) {
		jdbcValueBindings.bindAssignment( -1, newVersion, persister.getVersionMapping() );

		final var keyDescriptor = tableDescriptor.keyDescriptor();
		persister.getIdentifierMapping().breakDownJdbcValues(
				entityId,
				(index, jdbcValue, jdbcValueMapping) ->
						jdbcValueBindings.bindValue(
								jdbcValue,
								keyDescriptor.getSelectable( index ).getSelectionExpression(),
								ParameterUsage.RESTRICT
						),
				session
		);
		jdbcValueBindings.bindRestriction( -1, oldVersion, persister.getVersionMapping() );
		TenantIdHelper.validateIdentifierTenant( entityId, persister, session );
		persister.getRowLocator().bindRestrictions(
				rowLocation,
				tableDescriptor.name(),
				jdbcValueBindings,
				flushOperation.getJdbcOperation(),
				session
		);
	}

	@Override
	public OperationResultChecker getOperationResultChecker() {
		return this;
	}

	@Override
	public boolean checkResult(
			int affectedRowCount,
			PreparedStatement statement,
			int batchPosition,
			String sqlString,
			SessionFactoryImplementor sessionFactory) throws SQLException {
		return Checkers.identifiedResultsCheck(
				tableDescriptor.updateDetails().getExpectation(),
				affectedRowCount,
				statement,
				batchPosition,
				persister,
				tableDescriptor,
				entityId,
				sqlString,
				sessionFactory
		);
	}
}
