package org.hibernate.action.queue.internal.decompose.collection;

import java.util.AbstractMap.SimpleImmutableEntry;
import java.util.function.Consumer;
import java.util.function.Supplier;

import jakarta.annotation.Nonnull;

import org.hibernate.action.queue.spi.MutationKind;
import org.hibernate.action.queue.spi.bind.JdbcValueBindings;
import org.hibernate.action.queue.spi.decompose.collection.CollectionJdbcOperations.DeleteRowPlan;
import org.hibernate.action.queue.spi.decompose.collection.CollectionMutationPlanContributor;
import org.hibernate.action.queue.spi.decompose.collection.CollectionMutationTarget;
import org.hibernate.action.queue.spi.plan.FlushOperation;
import org.hibernate.engine.jdbc.mutation.ParameterUsage;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.TemporalMapping;
import org.hibernate.persister.entity.mutation.TemporalMutationHelper;
import org.hibernate.sql.ast.spi.model.LogicalTableUpdate;
import org.hibernate.sql.ast.spi.model.MutatingTableReference;
import org.hibernate.sql.ast.spi.model.builder.TableUpdateBuilderStandard;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.spi.mutation.MutationOperation;

import static org.hibernate.action.queue.internal.decompose.collection.CollectionMutationPlanSupport.applyRemoveRestrictions;
import static org.hibernate.action.queue.internal.decompose.collection.CollectionMutationPlanSupport.applyRowDeleteRestrictions;
import static org.hibernate.action.queue.internal.decompose.collection.CollectionMutationPlanSupport.bindDeleteRestrictions;
import static org.hibernate.action.queue.internal.decompose.collection.CollectionMutationPlanSupport.createTableMapping;
import static org.hibernate.action.queue.internal.decompose.collection.CollectionOrdinalSupport.Slot;
import static org.hibernate.action.queue.internal.decompose.collection.CollectionOrdinalSupport.calculateOrdinal;

/// Collection mutation contributor for single-table temporal state management.
///
/// @author Steve Ebersole
public class TemporalCollectionMutationPlanContributor implements CollectionMutationPlanContributor {
	private final TemporalMapping temporalMapping;

	public TemporalCollectionMutationPlanContributor(@Nonnull TemporalMapping temporalMapping) {
		this.temporalMapping = temporalMapping;
	}

	@Override
	public DeleteRowPlan buildDeleteRowPlan(
			DeleteRowPlanContext context,
			Supplier<DeleteRowPlan> standardPlanSupplier
	) {
		final var tableMapping = createTableMapping( context.tableDescriptor() );
		final var mutatingTable = new MutatingTableReference( tableMapping );
		final var updateBuilder = new TableUpdateBuilderStandard<>(
				(CollectionMutationTarget) context.persister(),
				mutatingTable,
				context.factory(),
				context.sqlWhereString()
		);
		applyRowDeleteRestrictions( context.persister(), updateBuilder );
		final var mutation = buildTemporalDeleteMutation( updateBuilder );
		return new DeleteRowPlan(
				mutation.createMutationOperation( null, context.factory() ),
				(collection, key, rowValue, rowPosition, session, valueBindings) -> {
					bindTemporalEndingValue( valueBindings, session );
					bindDeleteRestrictions(
							context.persister(),
							context.tableDescriptor().updateDetails(),
							collection,
							key,
							rowValue,
							rowPosition,
							session,
							valueBindings
					);
				}
		);
	}

	@Override
	public MutationOperation buildRemoveOperation(
			RemoveOperationContext context,
			Supplier<MutationOperation> standardOperationSupplier
	) {
		final var tableMapping = createTableMapping( context.tableDescriptor() );
		final var mutatingTable = new MutatingTableReference( tableMapping );
		final var updateBuilder = new TableUpdateBuilderStandard<>(
				(CollectionMutationTarget) context.persister(),
				mutatingTable,
				context.factory(),
				context.sqlWhereString()
		);
		applyRemoveRestrictions( context.persister(), updateBuilder );
		return buildTemporalDeleteMutation( updateBuilder ).createMutationOperation( null, context.factory() );
	}

	@Override
	public void bindRemoveValues(
			RemoveBindContext context,
			JdbcValueBindings valueBindings
	) {
		bindTemporalEndingValue( valueBindings, context.session() );
		CollectionMutationPlanContributor.super.bindRemoveValues( context, valueBindings );
	}

	@Override
	public boolean contributeValueChange(
			ValueChangeContext context,
			Consumer<FlushOperation> operationConsumer) {
		if ( context.jdbcOperations().deleteRowPlan() == null
			|| context.jdbcOperations().insertRowPlan() == null ) {
			return false;
		}

		final var valueChange = context.valueChange();
		final Object insertRowValue;
		final int entryIndex;
		if ( context.persister().getCollectionSemantics().getCollectionClassification().isMap() ) {
			insertRowValue = new SimpleImmutableEntry<>( valueChange.rowKey(), valueChange.newValue() );
			entryIndex = -1;
		}
		else {
			insertRowValue = valueChange.newValue();
			entryIndex = valueChange.bindingPosition();
		}
		operationConsumer.accept( new FlushOperation(
				context.tableDescriptor(),
				MutationKind.DELETE,
				context.jdbcOperations().deleteRowPlan().jdbcOperation(),
				new SingleRowDeleteBindPlan(
						context.persister(),
						context.collection(),
						context.key(),
						valueChange.replacedRow(),
						context.jdbcOperations().deleteRowPlan().restrictions()
				),
				calculateOrdinal( context.ordinalBase(), Slot.DELETE ),
				"DeleteValue[" + valueChange.rowKey() + "](" + context.persister().getRole() + ")"
		) );

		operationConsumer.accept( new FlushOperation(
				context.tableDescriptor(),
				MutationKind.INSERT,
				context.jdbcOperations().insertRowPlan().jdbcOperation(),
				new SingleRowInsertBindPlan(
						context.persister(),
						context.jdbcOperations().insertRowPlan().values(),
						context.collection(),
						context.key(),
						insertRowValue,
						entryIndex
				),
				calculateOrdinal( context.ordinalBase(), Slot.INSERT ),
				"InsertValue[" + valueChange.rowKey() + "](" + context.persister().getRole() + ")"
		) );
		return true;
	}

	private LogicalTableUpdate<?> buildTemporalDeleteMutation(@Nonnull TableUpdateBuilderStandard<?> builder) {
		final var end = new ColumnReference( builder.getMutatingTable(), temporalMapping.getEndingColumnMapping() );
		builder.addColumnAssignment( temporalMapping.createEndingValueBinding( end ) );
		builder.addNonKeyRestriction( temporalMapping.createNullEndingValueBinding( end ) );
		return builder.buildMutation();
	}

	private void bindTemporalEndingValue(
			@Nonnull JdbcValueBindings valueBindings,
			@Nonnull SharedSessionContractImplementor session
	) {
		if ( TemporalMutationHelper.isUsingParameters( session ) ) {
			valueBindings.bindValue(
					session.getCurrentChangesetIdentifier(),
					temporalMapping.getEndingColumnMapping().getSelectionExpression(),
					ParameterUsage.SET
			);
		}
	}
}
