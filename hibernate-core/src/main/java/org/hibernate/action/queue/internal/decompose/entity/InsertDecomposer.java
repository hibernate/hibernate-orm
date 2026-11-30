package org.hibernate.action.queue.internal.decompose.entity;

import org.hibernate.action.queue.spi.decompose.entity.EntityMutationPlanContributor;
import org.hibernate.action.queue.spi.decompose.entity.InsertCacheHandling;

import org.hibernate.action.internal.AbstractEntityInsertAction;
import org.hibernate.action.queue.spi.MutationKind;
import org.hibernate.action.queue.spi.bind.GeneratedValuesCollector;
import org.hibernate.action.queue.spi.bind.PostExecutionCallback;
import org.hibernate.action.queue.spi.bind.PreExecutionCallback;
import org.hibernate.action.queue.spi.decompose.DecompositionContext;
import org.hibernate.engine.internal.ForeignKeys;
import org.hibernate.engine.internal.Nullability;
import org.hibernate.sql.ast.spi.model.TableInsert;
import org.hibernate.action.queue.spi.plan.FlushOperation;
import org.hibernate.action.queue.internal.support.Helper;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.event.spi.PreInsertEvent;
import org.hibernate.persister.entity.EntityPersister;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;


/// [Decomposer][org.hibernate.action.queue.spi.decompose.entity.EntityActionDecomposer] for entity insert operations.
///
/// Converts an [AbstractEntityInsertAction] into a group of [FlushOperation] to be performed.
///
/// @apiNote Insert decomposition does not currently use an [EntityMutationPlanContributor].
/// State-management-specific graph mutation plans are contributed for logical
/// update/delete actions, where the logical action may need to be represented
/// by a different physical mutation shape.
///
/// @author Steve Ebersole
public class InsertDecomposer extends AbstractDecomposer<AbstractEntityInsertAction> {
	private final EntityInsertMutationPlanner insertMutationPlanner;
	private final EntityMutationPlanContributor mutationPlanContributor;

	private final String origin;

	public InsertDecomposer(EntityPersister entityPersister, SessionFactoryImplementor sessionFactory) {
		this( entityPersister, sessionFactory, EntityMutationPlanContributor.STANDARD );
	}

	public InsertDecomposer(
			EntityPersister entityPersister,
			SessionFactoryImplementor sessionFactory,
			EntityMutationPlanContributor mutationPlanContributor) {
		super( entityPersister, sessionFactory );

		this.insertMutationPlanner = new EntityInsertMutationPlanner( entityPersister, sessionFactory );
		this.mutationPlanContributor = mutationPlanContributor;

		this.origin = "EntityInsertAction(" + entityPersister.getEntityName() + ")";
	}

	/// Static set of table mutations used to perform the entity creation.
	public Map<String, TableInsert> getStaticInsertOperations() {
		return insertMutationPlanner.getStaticInsertOperations();
	}

	@Override
	public void decompose(
			AbstractEntityInsertAction action,
			int ordinalBase,
			SharedSessionContractImplementor session,
			DecompositionContext decompositionContext,
			Consumer<FlushOperation> operationConsumer) {
		final Object entity = action.getInstance();
		if ( decompositionContext != null && decompositionContext.isBeingDeletedInCurrentFlush( entity ) ) {
			return;
		}

		final boolean vetoed = preInsert( action, session );
		if ( vetoed ) {
			return;
		}

		// Nullify transient references before decomposing - this ensures bidirectional
		// associations are handled correctly and nullability checks are performed
		nullifyTransientReferencesIfNotAlready( action, session, decompositionContext );

		final Object identifier = action.getId();
		final Object[] state = action.getState();

		// apply any pre-insert in-memory value generation
		final boolean hasStateDependentGenerator =
				insertMutationPlanner.preInsertInMemoryValueGeneration( state, entity, session );

		final var insertable = entityPersister.getPropertyInsertability();
		final var valuesAnalysis =
				insertMutationPlanner.needsInsertValuesAnalysis()
						? new InsertValuesAnalysis( entityPersister, state )
						: null;
		final boolean[] effectiveInsertability =
				entityPersister.isDynamicInsert()
						? insertMutationPlanner.resolveInsertability( state )
						: insertable;
		final var effectiveGroup = insertMutationPlanner.resolveInsertOperations(
				effectiveInsertability,
				entity,
				identifier,
				hasStateDependentGenerator,
				session
		);

		final var generatedValuesCollector = GeneratedValuesCollector.forInsert( entityPersister, sessionFactory );
		if ( generatedValuesCollector != null && decompositionContext != null ) {
			generatedValuesCollector.setIdentifierHandle( decompositionContext.getGeneratedIdentifierHandle( entity ) );
		}
		final var cacheInsert = new InsertCacheHandling.CacheInsert();
		registerAfterTransactionCompletion( action, cacheInsert, session );
		final var postInsertHandling = new PostInsertHandling( action, generatedValuesCollector, cacheInsert );

		// Compute whether this entity insert needs identity pre-phase
		final boolean needsIdPrePhase = Helper.needsIdentityPrePhase(entityPersister, identifier);

		int localOrd = 0;
		FlushOperation previousOperation = null;
		for ( var tableDescriptor : entityPersister.getTableDescriptors() ) {
			if ( tableDescriptor.isInverse() ) {
				continue;
			}
			final var tableInsert = effectiveGroup.get( tableDescriptor.name() );

			if ( valuesAnalysis != null && !valuesAnalysis.include( tableDescriptor ) ) {
				continue;
			}
			final var bindPlan = insertMutationPlanner.createInsertBindPlan(
					tableDescriptor,
					entity,
					identifier,
					state,
					effectiveInsertability,
					action,
					generatedValuesCollector,
					decompositionContext
			);
			final var keyLookupInsert = insertMutationPlanner.resolveKeyLookupInsert(
					tableDescriptor,
					tableInsert,
					bindPlan,
					valuesAnalysis,
					session
			);

			final var op = new FlushOperation(
					tableDescriptor,
					MutationKind.INSERT,
					keyLookupInsert != null
							? keyLookupInsert.operation()
							: insertMutationPlanner.resolveJdbcInsertOperation(
									tableDescriptor.name(),
									tableInsert,
									valuesAnalysis
							),
					bindPlan,
					ordinalBase * 1_000 + (localOrd++),
					origin,
					keyLookupInsert != null
							? keyLookupInsert.shapeKey()
							: insertMutationPlanner.resolveStatementShapeKey(
									tableDescriptor.name(),
									tableInsert
							),
					needsIdPrePhase
			);

			if ( keyLookupInsert != null ) {
				op.setPreExecutionCallback( new PreExecutionCallback() {
					@Override
					public boolean requiresBatchFlush() {
						return false;
					}

					@Override
					public boolean beforeExecution(SessionImplementor executionSession) {
						if ( !bindPlan.areKeyLookupsCurrent( executionSession ) ) {
							// A later callback may have cleared an association or loaded its key.
							// Restore ordinary binding, including its checks for null/deleted targets.
							bindPlan.readKeysFrom( null );
							op.setJdbcOperation(
									insertMutationPlanner.resolveJdbcInsertOperation( tableDescriptor.name(), tableInsert, valuesAnalysis ),
									insertMutationPlanner.resolveStatementShapeKey( tableDescriptor.name(), tableInsert )
							);
						}
						return true;
					}
				} );
			}

			if ( needsIdPrePhase && tableDescriptor.isIdentifierTable() ) {
				// the operations which follow bind the identifier generated by this one
				op.setPostExecutionCallback( postInsertHandling::resolveIdentifier );
			}

			if ( previousOperation != null ) {
				operationConsumer.accept( previousOperation );
			}
			previousOperation = op;
		}

		if ( mutationPlanContributor == EntityMutationPlanContributor.STANDARD ) {
			emitTailOperation( previousOperation, postInsertHandling, operationConsumer );
		}
		else {
			final List<FlushOperation> additionalOperations = new ArrayList<>();
			mutationPlanContributor.contributeAdditionalInsert(
					new EntityMutationPlanContributor.InsertContext(
							entityPersister,
							action,
							ordinalBase,
							session,
							decompositionContext,
							entity,
							identifier,
							state,
							cacheInsert
					),
					additionalOperations::add
			);

			emitTailOperations( previousOperation, additionalOperations, postInsertHandling, operationConsumer );
		}
	}

	private void emitTailOperation(
			FlushOperation previousOperation,
			PostExecutionCallback postExecutionCallback,
			Consumer<FlushOperation> operationConsumer) {
		if ( previousOperation != null ) {
			previousOperation.setPostExecutionCallback( postExecutionCallback );
			operationConsumer.accept( previousOperation );
		}
	}

	private void emitTailOperations(
			FlushOperation previousOperation,
			List<FlushOperation> additionalOperations,
			PostExecutionCallback postExecutionCallback,
			Consumer<FlushOperation> operationConsumer) {
		if ( additionalOperations.isEmpty() ) {
			if ( previousOperation != null ) {
				previousOperation.setPostExecutionCallback( postExecutionCallback );
				operationConsumer.accept( previousOperation );
			}
			return;
		}

		if ( previousOperation != null ) {
			operationConsumer.accept( previousOperation );
		}
		for ( int i = 0; i < additionalOperations.size() - 1; i++ ) {
			operationConsumer.accept( additionalOperations.get( i ) );
		}
		final var lastOperation = additionalOperations.get( additionalOperations.size() - 1 );
		lastOperation.setPostExecutionCallback( postExecutionCallback );
		operationConsumer.accept( lastOperation );
	}

	private void registerAfterTransactionCompletion(
			AbstractEntityInsertAction action,
			InsertCacheHandling.CacheInsert cacheInsert,
			SharedSessionContractImplementor session) {
		final var callback = new InsertAfterTransactionCompletionHandling( action, cacheInsert );
		if ( callback.isNeeded( session ) ) {
			session.getTransactionCompletionCallbacks().registerCallback( callback );
		}
	}

	private void nullifyTransientReferencesIfNotAlready(
			AbstractEntityInsertAction action,
			SharedSessionContractImplementor session,
			DecompositionContext decompositionContext) {
		new ForeignKeys.Nullifier(
				action.getInstance(),
				false,
				action.isEarlyInsert(),
				session,
				entityPersister,
				decompositionContext ).nullifyTransientReferences( action.getState() );
		new Nullability( session, Nullability.NullabilityCheckType.CREATE )
				.checkNullability( action.getState(), entityPersister );
	}

	protected boolean preInsert(AbstractEntityInsertAction action, SharedSessionContractImplementor session) {
		action.executePreInsertCallbacks( session );

		final var listenerGroup = session.getFactory().getEventListenerGroups().eventListenerGroup_PRE_INSERT;
		if ( listenerGroup.isEmpty() ) {
			return false;
		}
		else {
			boolean veto = false;
			final var event = new PreInsertEvent(
					action.getInstance(),
					action.getId(),
					action.getState(),
					action.getPersister(),
					session
			);
			for ( var listener : listenerGroup.listeners() ) {
				veto |= listener.onPreInsert( event );
			}
			return veto;
		}
	}

}
