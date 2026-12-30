package org.hibernate.persister.state.spi;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Incubating;
import org.hibernate.action.queue.spi.CollectionEndpoint;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.RootClass;
import org.hibernate.metamodel.mapping.AuxiliaryMapping;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.persister.state.internal.AuditStateManagement;
import org.hibernate.persister.state.internal.HistoryStateManagement;
import org.hibernate.persister.state.internal.SoftDeleteStateManagement;
import org.hibernate.persister.state.internal.StandardStateManagement;
import org.hibernate.persister.state.internal.TemporalStateManagement;

/// Integrates a state-management strategy with Hibernate's mapping model and
/// mutation execution infrastructure.
///
/// The root contract identifies the state-management model for a mapping.
/// Its direct methods currently build the auxiliary mapping artifact used to
/// represent temporal, history, audit, and soft-delete state in the runtime
/// mapping model.  Legacy-only mutation hooks for that artifact are isolated in
/// [org.hibernate.metamodel.mapping.LegacyAuxiliaryMutationSupport].
///
/// Queue-specific execution concerns are exposed through nested integration
/// contracts:
///
/// - [#getGraphIntegration()] exposes graph action-queue decomposition
///   contributors.
/// - [#getLegacyIntegration()] exposes legacy action-queue coordinator
///   factories.
/// - [#getMutationQueryIntegration()] maintains the state of entities and
///   collections modified by mutation queries.
///
/// This separation keeps graph decomposition from depending on legacy
/// coordinator concepts, and keeps the explicit legacy coordinator surface
/// isolated for eventual removal.
///
/// Every concrete implementation of this interface should declare a field
/// `public static final StateManagement INSTANCE`.
///
/// @see StandardStateManagement
/// @see SoftDeleteStateManagement
/// @see TemporalStateManagement
/// @see HistoryStateManagement
/// @see AuditStateManagement
///
/// @author Gavin King
/// @since 7.4
@Incubating(since = "7.4")
public interface StateManagement {

	/// Creates the auxiliary entity mapping required by this state-management
	/// strategy, or `null` when the entity does not need one.
	///
	/// Auxiliary mappings are rooted in the mapping model.  Legacy-only mutation
	/// behavior is exposed separately through
	/// [org.hibernate.metamodel.mapping.LegacyAuxiliaryMutationSupport].
	@Nullable
	AuxiliaryMapping createAuxiliaryMapping(
			@Nonnull EntityPersister persister,
			@Nonnull RootClass bootDescriptor,
			@Nonnull AuxiliaryMappingCreationContext creationContext);

	/// Creates the auxiliary collection mapping required by this
	/// state-management strategy, or `null` when the collection does not need
	/// one.
	///
	/// Auxiliary mappings are rooted in the mapping model.  Legacy-only mutation
	/// behavior is exposed separately through
	/// [org.hibernate.metamodel.mapping.LegacyAuxiliaryMutationSupport].
	@Nullable
	AuxiliaryMapping createAuxiliaryMapping(
			@Nonnull PluralAttributeMapping pluralAttributeMapping,
			@Nonnull Collection bootDescriptor,
			@Nonnull AuxiliaryMappingCreationContext creationContext);

	/// Contributes the restrictions by which an `UPDATE` or `DELETE` locates
	/// the row of an instance of the given entity, in addition to the identifier
	/// of the instance. The restrictions are applied by both action queues to
	/// every statement which updates or deletes the row.
	///
	/// A state management strategy which keeps more than one row for a given
	/// identifier in a table of the entity should contribute the restrictions
	/// which distinguish the current row of an instance. A strategy which
	/// maintains rows of an auxiliary table, such as a history table or an
	/// audit log table, should contribute the restrictions which distinguish
	/// the row it updates there.
	///
	/// This method is called after the mapping model of the entity is created.
	///
	/// @param persister the entity, which might be a subclass of the entity
	///                  to which this strategy was assigned
	/// @param restrictions collects the restrictions
	///
	/// @see org.hibernate.persister.entity.mutation.RowLocator
	///
	/// @since 8.0
	default void contributeRowRestrictions(
			@Nonnull EntityPersister persister,
			@Nonnull RowRestrictionCollector restrictions) {
	}

	/// Creates support for writes to this entity by the given one-to-many
	/// collection. Called on the strategy of the element once the entity
	/// persisters are initialized. Return [ElementMutationSupport#NONE] if
	/// the writes require no additional work.
	///
	/// @since 8.1
	@Nonnull
	default ElementMutationSupport createElementMutationSupport(
			@Nonnull CollectionPersister collection,
			@Nonnull Collection bootDescriptor
	) {
		return ElementMutationSupport.NONE;
	}

	/// Gives the strategy a chance to retain the collection snapshot before
	/// either action queue updates or removes the collection.
	///
	/// @param removing whether the collection is being removed
	/// @return whether a removal must be processed even if the current snapshot is empty
	/// @since 8.1
	default boolean prepareCollectionSnapshot(
			@Nonnull CollectionEndpoint endpoint,
			@Nonnull PersistentCollection<?> collection,
			boolean removing,
			@Nonnull SharedSessionContractImplementor session
	) {
		return false;
	}

	/// Provides the graph action-queue integration for this state-management
	/// strategy.
	///
	/// The default integration contributes standard entity and collection
	/// mutation plans.
	@Nonnull
	default StateManagementGraphIntegration getGraphIntegration() {
		return StateManagementGraphIntegration.STANDARD;
	}

	/// Provides the mutation query integration for this state-management
	/// strategy.
	///
	/// The default integration keeps no state for the entities and collections
	/// which a mutation query modifies.
	///
	/// @since 8.1
	@Nonnull
	default StateManagementMutationQueryIntegration getMutationQueryIntegration() {
		return StateManagementMutationQueryIntegration.STANDARD;
	}

	/// Provides the legacy action-queue integration for this state-management
	/// strategy.
	///
	/// This is the coordinator-based integration used by the legacy queue.  It
	/// is intentionally isolated from the root contract so the legacy surface can
	/// be retired without disturbing mapping semantics or graph integration.
	@Nonnull
	StateManagementLegacyIntegration getLegacyIntegration();
}
