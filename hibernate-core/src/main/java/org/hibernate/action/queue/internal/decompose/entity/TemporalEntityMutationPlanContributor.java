package org.hibernate.action.queue.internal.decompose.entity;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import jakarta.annotation.Nonnull;

import org.hibernate.action.queue.internal.decompose.collection.DecompositionSupport;
import org.hibernate.action.queue.spi.MutationKind;
import org.hibernate.action.queue.spi.bind.GeneratedValuesCollector;
import org.hibernate.action.queue.spi.decompose.entity.EntityMutationPlanContributor;
import org.hibernate.action.queue.spi.meta.EntityTableDescriptor;
import org.hibernate.action.queue.spi.meta.TableDescriptorAsTableMapping;
import org.hibernate.action.queue.spi.plan.FlushOperation;
import org.hibernate.bytecode.enhance.spi.LazyPropertyInitializer;
import org.hibernate.dialect.identity.spi.IdentityColumnSupport.IdentityInsertCommands;
import org.hibernate.engine.OptimisticLockStyle;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.generator.BeforeExecutionGenerator;
import org.hibernate.metamodel.mapping.AttributeMapping;
import org.hibernate.metamodel.mapping.TemporalMapping;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.sql.spi.mutation.MutationOperation;
import org.hibernate.sql.spi.mutation.MutationType;
import org.hibernate.sql.spi.mutation.TableMapping;
import org.hibernate.sql.ast.spi.model.builder.RestrictedTableMutationBuilder;

import static org.hibernate.action.queue.internal.decompose.entity.DecompositionHelper.isIncludedInOptimisticLock;
import static org.hibernate.generator.EventType.UPDATE;
import static org.hibernate.persister.entity.mutation.TemporalMutationHelper.createRevisionEndBuilder;
import static org.hibernate.persister.entity.mutation.TemporalMutationHelper.isRevisionFromCurrentTransaction;
import static org.hibernate.persister.entity.mutation.TemporalMutationHelper.isTemporalTable;

/// Graph mutation plan contributor for single-table temporal entity mutations.
///
/// @author Steve Ebersole
public class TemporalEntityMutationPlanContributor implements EntityMutationPlanContributor {
	private final EntityPersister entityPersister;
	private final SessionFactoryImplementor sessionFactory;
	private final TemporalMapping temporalMapping;
	private final EntityInsertMutationPlanner insertMutationPlanner;
	private final MutationOperation[] staticEndOperations;
	private final MutationOperation unversionedStaticEndOperation;
	private final IdentityInsertCommands identityInsertCommands;

	public TemporalEntityMutationPlanContributor(
			EntityPersister entityPersister,
			SessionFactoryImplementor sessionFactory) {
		this.entityPersister = entityPersister;
		this.sessionFactory = sessionFactory;
		this.temporalMapping = entityPersister.getTemporalMapping();
		this.identityInsertCommands = entityPersister.getGenerator().requiresIdentityColumn()
				? sessionFactory.getJdbcServices().getDialect().getIdentityColumnSupport()
						.getExplicitIdentityInsertCommands( entityPersister.getIdentifierTableName() )
				: null;
		this.insertMutationPlanner = new EntityInsertMutationPlanner( entityPersister, sessionFactory );
		final var staticLockStyle = entityPersister.optimisticLockStyle().isVersion()
				&& entityPersister.getVersionMapping() != null ? OptimisticLockStyle.VERSION : OptimisticLockStyle.NONE;
		final var tables = entityPersister.getTableDescriptors();
		staticEndOperations = new MutationOperation[tables.length];
		for ( int i = 0; i < tables.length; i++ ) {
			if ( isTemporalTable( entityPersister, tables[i].name() ) ) {
				staticEndOperations[i] = buildEndOperation(
						tables[i],
						MutationType.UPDATE,
						null,
						null,
						staticLockStyle,
						null
				);
			}
		}
		unversionedStaticEndOperation = staticLockStyle.isVersion()
				? buildEndOperation(
						entityPersister.getIdentifierTableDescriptor(),
						MutationType.UPDATE,
						null,
						null,
						OptimisticLockStyle.NONE,
						null
				)
				: staticEndOperations[0];
	}

	@Override
	public boolean contributeReplacementUpdate(
			UpdateContext context,
			Consumer<FlushOperation> operationConsumer) {
		if ( context.isBeingDeleted() ) {
			// The delete closes this row in place. Preserve its historical association values.
			operationConsumer.accept( DecompositionSupport.createNoOpCallbackCarrier(
					entityPersister.getIdentifierTableDescriptor(), context.ordinalBase() * 1_000,
					new PostUpdateHandling( context.action(), context.cacheUpdate(), context.previousVersion(),
							null, context.entityEntry(), true ) ) );
			return true;
		}
		// A transaction may flush repeatedly, but all its updates belong to the same changeset.
		final var action = context.action();
		if ( entityPersister.excludedFromTemporalVersioning( action.getDirtyFields(), action.hasDirtyCollection() )
				|| context.isBeingInserted()
				|| isRevisionFromCurrentTransaction( entityPersister, context.identifier(), context.session() ) ) {
			return false;
		}

		initializeStateForRevisionInsert( context );

		final var end = contributeEndOperations(
				context.ordinalBase(),
				"EntityUpdateAction(" + entityPersister.getEntityName() + ")",
				context.identifier(),
				context.rowId(),
				context.previousVersion(),
				context.previousState(),
				context.session(),
				null,
				operationConsumer
		);
		contributeReplacementInsert( context, insert -> {
			// Inserts may be batched with a different entity's insert from the same flush.
			insert.addExecutionPrerequisite( end );
			operationConsumer.accept( insert );
		} );
		return true;
	}

	@Override
	public boolean contributeReplacementDelete(
			DeleteContext context,
			Consumer<FlushOperation> operationConsumer) {
		final var entityEntry = context.session().getPersistenceContextInternal().getEntry( context.action().getInstance() );
		final Object[] loadedState = entityEntry == null ? context.state() : entityEntry.getLoadedState();
		final Object rowId = entityEntry == null ? null : entityEntry.getRowId();
		contributeEndOperations(
				context.ordinalBase(),
				"EntityDeleteAction(" + entityPersister.getEntityName() + ")",
				context.identifier(),
				rowId,
				context.version(),
				loadedState,
				context.session(),
				context,
				operationConsumer
		);
		return true;
	}

	private FlushOperation contributeEndOperations(
			int ordinalBase,
			String description,
			Object identifier,
			Object rowId,
			Object version,
			Object[] loadedState,
			SharedSessionContractImplementor session,
			DeleteContext delete,
			Consumer<FlushOperation> consumer
	) {
		final var lockStyle = effectiveOptimisticLockStyle( version, loadedState );
		final var type = delete != null && isRevisionFromCurrentTransaction( entityPersister, identifier, session )
				? MutationType.DELETE
				: MutationType.UPDATE;
		final boolean dynamic = type == MutationType.DELETE || rowId != null || lockStyle.isAllOrDirty()
				|| entityPersister.getRowLocator().hasKeyRestrictions() && loadedState != null;
		final var tables = entityPersister.getTableDescriptors();
		FlushOperation previous = null;
		int ordinal = ordinalBase * 1_000;
		// End the subclass rows first, so even a physical delete ends with the root row.
		for ( int i = tables.length - 1; i >= 0; i-- ) {
			final var table = tables[i];
			if ( staticEndOperations[i] != null ) {
				final var operation = dynamic
						? buildEndOperation( table, type, rowId, loadedState, lockStyle, session )
						: table.isIdentifierTable() && !lockStyle.isVersion()
								? unversionedStaticEndOperation
								: staticEndOperations[i];
				final var end = createEndOperation(
						table,
						ordinal++,
						description,
						identifier,
						rowId,
						version,
						loadedState,
						lockStyle,
						operation
				);
				if ( previous != null ) {
					end.addExecutionPrerequisite( previous );
				}
				else if ( delete != null ) {
					end.setPreExecutionCallback( delete.postDeleteHandling().getPreDeleteHandling() );
				}
				if ( delete != null && table.isIdentifierTable() ) {
					end.setPostExecutionCallback( delete.postDeleteHandling() );
				}
				consumer.accept( end );
				previous = end;
			}
		}
		assert previous != null;
		return previous;
	}

	private FlushOperation createEndOperation(
			EntityTableDescriptor table,
			int ordinal,
			String description,
			Object identifier,
			Object rowId,
			Object version,
			Object[] loadedState,
			OptimisticLockStyle effectiveOptLockStyle,
			MutationOperation operation
	) {
		final var flushOperation = new FlushOperation(
				table,
				operation.getMutationType() == MutationType.DELETE ? MutationKind.DELETE : MutationKind.UPDATE,
				operation,
				new EntityTemporalEndBindPlan(
						table,
						entityPersister,
						temporalMapping,
						identifier,
						rowId,
						version,
						loadedState,
						effectiveOptLockStyle,
						operation.getMutationType()
				),
				ordinal,
				description
		);
		// An ending update does not collect values generated by the mapped update delegate.
		if ( flushOperation.getKind() == MutationKind.UPDATE && entityPersister.getUpdateDelegate() != null ) {
			flushOperation.disableBatching();
		}
		return flushOperation;
	}

	private void contributeReplacementInsert(
			UpdateContext context,
			Consumer<FlushOperation> operationConsumer) {
		generateReplacementValues( context );
		final var effectiveInsertability = revisionInsertability( context );
		final boolean reusingGeneratedIdentifier = entityPersister.isIdentifierAssignedByInsert();
		final var generatedValuesCollector = reusingGeneratedIdentifier
				? GeneratedValuesCollector.forReplacementInsert( entityPersister, sessionFactory )
				: GeneratedValuesCollector.forInsert( entityPersister, sessionFactory );
		final var insertGroup = insertMutationPlanner.resolveInsertOperations(
				effectiveInsertability,
				context.entity(),
				context.identifier(),
				effectiveInsertability != entityPersister.getPropertyInsertability(),
				context.session(),
				!reusingGeneratedIdentifier || generatedValuesCollector != null
		);

		final var insertValuesAnalysis = new InsertValuesAnalysis( entityPersister, context.state() );
		final var postUpdateHandling = new PostUpdateHandling(
				context.action(),
				context.cacheUpdate(),
				context.previousVersion(),
				generatedValuesCollector,
				context.entityEntry()
		);

		int localOrd = entityPersister.getTableDescriptors().length;
		FlushOperation previousOperation = null;
		for ( var tableDescriptor : entityPersister.getTableDescriptors() ) {
			if ( !tableDescriptor.isInverse() && insertValuesAnalysis.include( tableDescriptor ) ) {
				final var operation = insertGroup.get( tableDescriptor.name() )
						.createMutationOperation( insertValuesAnalysis, sessionFactory );
				final var op = new FlushOperation(
						tableDescriptor,
						MutationKind.INSERT,
						operation,
						insertMutationPlanner.createInsertBindPlan(
								tableDescriptor,
								context.entity(),
								context.identifier(),
								context.state(),
								effectiveInsertability,
								null,
								generatedValuesCollector,
								context.decompositionContext()
						),
						context.ordinalBase() * 1_000 + (localOrd++),
						"EntityUpdateAction(" + entityPersister.getEntityName() + ")"
				);

				if ( reusingGeneratedIdentifier && tableDescriptor.isIdentifierTable() ) {
					if ( identityInsertCommands != null ) {
						op.disableBatching();
						op.setExecutionMonitor( new ExplicitIdentityInsert( identityInsertCommands ) );
					}
					else if ( entityPersister.getInsertDelegate() != null ) {
						op.disableBatching();
					}
				}

				if ( previousOperation != null ) {
					operationConsumer.accept( previousOperation );
				}
				previousOperation = op;
			}
		}

		if ( previousOperation != null ) {
			final var key = context.session().generateEntityKey( context.identifier(), entityPersister );
			previousOperation.setPostExecutionCallback(
					session -> session.getPersistenceContextInternal().registerUpdatedTemporalRevision( key )
			);
			final var rowIdMapping = entityPersister.getRowIdMapping();
			if ( rowIdMapping != null ) {
				// A replacement is a different physical row. Fall back to the entity key if
				// the insert delegate did not return its row ID.
				previousOperation.setPostExecutionCallback( session -> {
					final var rowId = generatedValuesCollector == null ? null
							: generatedValuesCollector.generatedValues().getGeneratedValue( rowIdMapping );
					session.getPersistenceContextInternal().replaceEntityEntryRowId( context.entity(), rowId );
				} );
			}
			previousOperation.setPostExecutionCallback( postUpdateHandling );
			operationConsumer.accept( previousOperation );
		}
	}

	/// A revision insert must bind update-only and conditionally generated Java values.
	@Nonnull
	private boolean[] revisionInsertability(@Nonnull UpdateContext context) {
		var insertability = insertMutationPlanner.resolveInsertability( context.state() );
		if ( entityPersister.hasPreUpdateGeneratedProperties() || entityPersister.hasPreInsertGeneratedProperties() ) {
			final var generators = entityPersister.getGenerators();
			for ( int i = 0; i < generators.length; i++ ) {
				final var generator = generators[i];
				if ( generator != null
						&& ( generator.generatesOnUpdate() && !insertability[i]
							|| generator.generatesOnInsert() && generator.generatedOnExecution() )
						&& generator.generatedBeforeExecution( context.entity(), context.session() ) ) {
					if ( insertability == entityPersister.getPropertyInsertability() ) {
						insertability = insertability.clone();
					}
					insertability[i] = true;
				}
			}
		}
		return insertability;
	}

	/// A replacement row must also contain the insertable values omitted from this update's state.
	private void initializeStateForRevisionInsert(@Nonnull UpdateContext context) {
		final var insertable = entityPersister.getPropertyInsertability();
		final var state = context.state();
		List<AttributeMapping> missing = null;
		for ( var attribute : entityPersister.getIdentifierTableDescriptor().attributes() ) {
			final int index = attribute.getStateArrayPosition();
			if ( insertable[index] && state[index] == LazyPropertyInitializer.UNFETCHED_PROPERTY
					&& !attribute.isPluralAttributeMapping() ) {
				if ( missing == null ) {
					missing = new ArrayList<>();
				}
				missing.add( attribute );
			}
		}
		if ( missing != null ) {
			final var entity = context.entity();
			entityPersister.initializeLazyProperties( entity, missing, context.session() );
			for ( var attribute : missing ) {
				state[attribute.getStateArrayPosition()] = attribute.getValue( entity );
			}
		}
	}

	private void generateReplacementValues(UpdateContext context) {
		if ( !entityPersister.hasPreUpdateGeneratedProperties() ) {
			return;
		}
		final var generators = entityPersister.getGenerators();
		for ( int i = 0; i < generators.length; i++ ) {
			final var generator = generators[i];
			if ( generator instanceof BeforeExecutionGenerator beforeExecution
					&& generator.generatesOnUpdate()
					&& generator.generatedBeforeExecution( context.entity(), context.session() ) ) {
				// The physical insert represents an update to an existing entity.
				final Object value = beforeExecution.generate( context.session(), context.entity(), context.state()[i], UPDATE );
				context.state()[i] = value;
				entityPersister.setValue( context.entity(), i, value );
			}
		}
	}

	private OptimisticLockStyle effectiveOptimisticLockStyle(Object version, Object[] loadedState) {
		final var optimisticLockStyle = entityPersister.optimisticLockStyle();
		if ( optimisticLockStyle.isVersion() ) {
			return version == null || entityPersister.getVersionMapping() == null
					? OptimisticLockStyle.NONE
					: optimisticLockStyle;
		}
		return optimisticLockStyle.isAllOrDirty() && loadedState == null
				? OptimisticLockStyle.NONE
				: optimisticLockStyle;
	}

	private MutationOperation buildEndOperation(
			EntityTableDescriptor tableDescriptor,
			MutationType type,
			Object rowId,
			Object[] loadedState,
			OptimisticLockStyle effectiveOptLockStyle,
			SharedSessionContractImplementor session
	) {
		final var tableMapping = new TableDescriptorAsTableMapping(
				tableDescriptor,
				tableDescriptor.getRelativePosition(),
				tableDescriptor.isIdentifierTable(),
				false
		);
		final var builder = createRevisionEndBuilder( entityPersister, tableMapping, type );
		addKeyRestriction( builder, tableDescriptor, rowId );
		if ( effectiveOptLockStyle.isVersion() ) {
			addVersionRestriction( builder, tableDescriptor );
		}
		addNonVersionOptimisticLockRestrictions( builder, tableDescriptor, loadedState, effectiveOptLockStyle, session );
		// The row locator restricts the statement to the row whose period of validity
		// has not ended. The key columns of a row with no loaded state are unknown.
		final var rowLocator = entityPersister.getRowLocator();
		rowLocator.applyRestrictions(
				tableDescriptor.name(),
				builder,
				rowLocator.locate( loadedState, session ),
				TableMapping::getUpdateDetails
		);

		return builder.buildMutation().createMutationOperation( null, sessionFactory );
	}

	private void addKeyRestriction(
			RestrictedTableMutationBuilder<?, ?> builder,
			EntityTableDescriptor tableDescriptor,
			Object rowId) {
		if ( rowId != null && tableDescriptor.isIdentifierTable() && entityPersister.getRowIdMapping() != null ) {
			builder.addKeyRestrictionLeniently( entityPersister.getRowIdMapping() );
		}
		else {
			builder.addKeyRestrictions( tableDescriptor.keyDescriptor() );
		}
	}

	private void addVersionRestriction(
			RestrictedTableMutationBuilder<?, ?> builder,
			EntityTableDescriptor tableDescriptor) {
		final var versionMapping = entityPersister.getVersionMapping();
		if ( versionMapping != null
				&& entityPersister.optimisticLockStyle().isVersion()
				&& tableDescriptor.name().equals( entityPersister.physicalTableNameForMutation( versionMapping ) ) ) {
			builder.addOptimisticLockRestriction( versionMapping );
		}
	}

	private void addNonVersionOptimisticLockRestrictions(
			RestrictedTableMutationBuilder<?, ?> builder,
			EntityTableDescriptor tableDescriptor,
			Object[] loadedState,
			OptimisticLockStyle effectiveOptLockStyle,
			SharedSessionContractImplementor session) {
		if ( loadedState != null && effectiveOptLockStyle.isAllOrDirty() ) {
			final boolean[] versionability = entityPersister.getPropertyVersionability();
			for ( int i = 0; i < tableDescriptor.attributes().size(); i++ ) {
				final var attribute = tableDescriptor.attributes().get( i );
				if ( isIncludedInOptimisticLock( attribute, versionability, loadedState ) ) {
					attribute.breakDownJdbcValues(
							loadedState[attribute.getStateArrayPosition()],
							(valueIndex, jdbcValue, jdbcValueMapping) -> {
								if ( !jdbcValueMapping.isFormula() ) {
									if ( jdbcValue == null ) {
										builder.addNullOptimisticLockRestriction( jdbcValueMapping );
									}
									else {
										builder.addOptimisticLockRestriction( jdbcValueMapping );
									}
								}
							},
							session
					);
				}
			}
		}
	}
}
