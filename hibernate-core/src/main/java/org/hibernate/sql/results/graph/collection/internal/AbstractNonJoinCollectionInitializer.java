package org.hibernate.sql.results.graph.collection.internal;

import java.util.IdentityHashMap;
import java.util.function.Supplier;

import org.hibernate.cascade.spi.CascadingActions;
import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.spi.FetchOptions;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.loader.ast.spi.CascadingFetchProfile;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.results.graph.AssemblerCreationState;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.InitializerParent;

import jakarta.annotation.Nullable;

import static java.util.Collections.newSetFromMap;
import static org.hibernate.sql.results.graph.entity.internal.EntityInitializerImpl.hasCascadeRefreshParents;
import static org.hibernate.sql.results.graph.entity.internal.EntityInitializerImpl.secondaryLoad;

/**
 * Base support for CollectionInitializer implementations that don't join data
 *
 * @author Steve Ebersole
 */
public abstract class AbstractNonJoinCollectionInitializer<Data extends AbstractCollectionInitializer.CollectionInitializerData>
		extends AbstractCollectionInitializer<Data> {

	private final boolean cascadeRefresh;
	private final boolean refreshCascadeInterrupted;

	public AbstractNonJoinCollectionInitializer(
			NavigablePath collectionPath,
			PluralAttributeMapping collectionAttributeMapping,
			InitializerParent<?> parent,
			@Nullable DomainResult<?> collectionKeyResult,
			boolean isResultInitializer,
			FetchOptions fetchOptions,
			AssemblerCreationState creationState) {
		super(
				collectionPath,
				collectionAttributeMapping,
				parent,
				collectionKeyResult,
				isResultInitializer,
				fetchOptions,
				creationState
		);
		cascadeRefresh =
				collectionAttributeMapping.getAttributeMetadata().getCascadeStyle()
						.doCascade( CascadingActions.REFRESH );
		refreshCascadeInterrupted = cascadeRefresh && !hasCascadeRefreshParents( parent );
	}

	protected void resolveInstance(Data data, boolean isEager) {
		resolveAtOwnerChangeset( data, () -> resolveCollectionInstance( data, isEager ) );
	}

	private void resolveCollectionInstance(Data data, boolean isEager) {
		if ( data.getState() == State.KEY_RESOLVED ) {
			resolveCollectionKey( data, false );
			if ( data.getState() == State.KEY_RESOLVED ) {
				assert owningEntityInitializer != null;
				final var rowProcessingState = data.getRowProcessingState();
				final var owningEntityData = owningEntityInitializer.getData( rowProcessingState );
				final Object owner = owningEntityInitializer.getTargetInstance( owningEntityData );
				// An owner which is already initialized is initialized by some other initializer,
				// in this row or in a previous row, so the value produced here is never assigned
				// to it. It doesn't make sense to create the collection, eager or lazy, unless
				// it must be initialized according to the options of this fetch, or its elements
				// are read from the current row.
				final boolean ownerInitialized = owningEntityData.getState() == State.INITIALIZED;
				if ( ownerInitialized && !readsCollectionFromRow()
						&& !( isEager && hasLocalFetchOptions() && owner != null ) ) {
					data.setState( State.MISSING );
				}
				else {
					// This initializer is done initializing, since this is only invoked for delayed or select initializers
					data.setState( State.INITIALIZED );

					final var session = rowProcessingState.getSession();
					final var persistenceContext = session.getPersistenceContextInternal();
					final var collectionKey = data.collectionKey;
					assert collectionKey != null;

					// The collection is resolved by its key, and never read from the owner, since
					// an owner claimed by another initializer in this row is not yet hydrated
					final var loadingEntry =
							persistenceContext.getLoadContexts()
									.findLoadingCollectionEntry( collectionKey );
					if ( loadingEntry != null ) {
						final var collectionInstance = loadingEntry.getCollectionInstance();
						data.setCollectionInstance( collectionInstance );
						if ( collectionInstance.getOwner() == null ) {
							assert owner != null;
							collectionInstance.setOwner( owner );
						}
					}
					else {
						final var existing = persistenceContext.getCollection( collectionKey );
						if ( existing != null ) {
							data.setCollectionInstance( existing );
							if ( existing.getOwner() == null ) {
								assert owner != null;
								existing.setOwner( owner );
							}
							if ( isEager && hasLocalFetchOptions() && !existing.wasInitialized() ) {
								// An existing wrapper may still need the options of this eager fetch,
								// even if the owner remains RESOLVED to initialize a lazy basic attribute.
								addBatchLoadableCollection( existing, session );
								addNonLazyCollection( data, existing );
							}
						}
						else {
							final var persister = collectionAttributeMapping.getCollectionDescriptor();
							final Object key = collectionKey.getKey();
							final var collection =
									persister.getCollectionSemantics()
											.instantiateWrapper( key, persister, session );
							data.setCollectionInstance( collection );
							assert owner != null;
							collection.setOwner( owner );
							withFetchOptions(
									session,
									() -> {
										persistenceContext.addUninitializedCollection(
												persister,
												collection,
												key,
												isReadOnly( collectionKey, rowProcessingState, session )
										);
										return null;
									}
							);
							if ( isEager ) {
								addNonLazyCollection( data, collection );
							}
							if ( persister.isArray() ) {
								persistenceContext.addCollectionHolder( collection );
							}
						}
					}
				}
			}
		}
	}

	/**
	 * Whether the elements of the collection are read from the current row, so
	 * that the collection is resolved even if its owner is already initialized.
	 */
	protected boolean readsCollectionFromRow() {
		return false;
	}

	protected void resolveInstance(Object instance, Data data, boolean isEager) {
		resolveAtOwnerChangeset( data, () -> resolveExistingCollectionInstance( instance, data, isEager ) );
	}

	private void resolveExistingCollectionInstance(Object instance, Data data, boolean isEager) {
		if ( instance == null ) {
			setMissing( data );
		}
		else {
			final var rowProcessingState = data.getRowProcessingState();
			final var persistentCollection = getCollection( data, instance );
			// resolving the collection key seems unnecessary
//			collectionKeyValue = persistentCollection.getKey();
//			resolveCollectionKey( rowProcessingState, false );
			data.setCollectionInstance( persistentCollection );
			// This initializer is done initializing, since this is only invoked for delayed or select initializers
			data.setState( State.INITIALIZED );
			if ( isEager && !persistentCollection.wasInitialized() ) {
				addBatchLoadableCollection( persistentCollection, rowProcessingState.getSession() );
				addNonLazyCollection( data, persistentCollection );
			}
			if ( collectionKeyResultAssembler != null && rowProcessingState.needsResolveState() ) {
				// Resolve the state of the identifier if result caching is enabled, and this is not a query cache hit
				collectionKeyResultAssembler.resolveState( rowProcessingState );
			}
		}
	}

	private void addBatchLoadableCollection(
			PersistentCollection<?> collection,
			SharedSessionContractImplementor session) {
		withFetchOptions(
				session,
				() -> {
					final var persistenceContext = session.getPersistenceContextInternal();
					final var collectionEntry = persistenceContext.getCollectionEntry( collection );
					if ( collectionEntry != null ) {
						final var persister = collectionEntry.getLoadedPersister();
						if ( persister != null
								&& session.getLoadQueryInfluencers().effectivelyBatchLoadable( persister ) ) {
							persistenceContext.getBatchFetchQueue()
									.addBatchLoadableCollection( collection, collectionEntry );
						}
					}
					return null;
				}
		);
	}

	protected void addNonLazyCollection(Data data, PersistentCollection<?> collection) {
		if ( hasLocalFetchOptions() || isBeyondRefreshCascade( data ) ) {
			var nonLazyCollections = data.nonLazyCollections;
			if ( nonLazyCollections == null ) {
				nonLazyCollections = data.nonLazyCollections = newSetFromMap( new IdentityHashMap<>() );
			}
			nonLazyCollections.add( collection );
		}
		else {
			data.getRowProcessingState().getSession().getPersistenceContextInternal()
					.addNonLazyCollection( collection );
		}
	}

	private boolean hasLocalFetchOptions() {
		return fetchOptions.hasOptions();
	}

	/**
	 * Whether a refresh is in progress which does not cascade to this collection,
	 * though the collection cascades refresh. The persistence context initializes
	 * its collections when the refresh has loaded everything else, as if the
	 * refresh did cascade to them, so this initializer has to initialize the
	 * collection by itself.
	 */
	private boolean isBeyondRefreshCascade(Data data) {
		if ( !cascadeRefresh ) {
			return false;
		}
		final var influencers = data.getRowProcessingState().getSession().getLoadQueryInfluencers();
		return influencers.isInternalFetchProfileSuspended( CascadingFetchProfile.REFRESH )
			|| refreshCascadeInterrupted
				&& influencers.getEnabledCascadingFetchProfile() == CascadingFetchProfile.REFRESH;
	}

	@Override
	public void endLoading(Data data) {
		super.endLoading( data );
		final var nonLazyCollections = data.nonLazyCollections;
		if ( nonLazyCollections != null ) {
			final var session = data.getRowProcessingState().getSession();
			final Supplier<?> initialization =
					() -> {
						for ( var collection : nonLazyCollections ) {
							// A collection which is also join fetched by some other initializer
							// is initialized when the loading of the collections is finished
							if ( !collection.isInitializing() ) {
								collection.forceInitialization();
							}
						}
						return null;
					};
			secondaryLoad(
					!refreshCascadeInterrupted,
					session,
					() -> {
						withFetchOptions( session, initialization );
						return null;
					}
			);
			nonLazyCollections.clear();
			data.nonLazyCollections = null;
		}
	}

}
