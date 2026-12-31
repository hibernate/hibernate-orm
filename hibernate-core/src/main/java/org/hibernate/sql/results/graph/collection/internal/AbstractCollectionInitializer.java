package org.hibernate.sql.results.graph.collection.internal;

import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.spi.CollectionKey;
import org.hibernate.engine.spi.FetchOptions;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.results.graph.AssemblerCreationState;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.DomainResultAssembler;
import org.hibernate.sql.results.graph.Initializer;
import org.hibernate.sql.results.graph.InitializerData;
import org.hibernate.sql.results.graph.InitializerParent;
import org.hibernate.sql.results.graph.collection.CollectionInitializer;
import org.hibernate.sql.results.graph.entity.EntityInitializer;
import org.hibernate.sql.results.graph.entity.internal.OwnerChangeset;
import org.hibernate.sql.results.graph.internal.AbstractInitializer;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;
import org.hibernate.type.Type;

import jakarta.annotation.Nullable;


/**
 * Base support for CollectionInitializer implementations
 *
 * @author Steve Ebersole
 */
public abstract class AbstractCollectionInitializer<Data extends AbstractCollectionInitializer.CollectionInitializerData>
		extends AbstractInitializer<Data> implements CollectionInitializer<Data> {
	protected final NavigablePath collectionPath;
	protected final PluralAttributeMapping collectionAttributeMapping;
	protected final @Nullable Type keyTypeForEqualsHashCode;
	protected final boolean isResultInitializer;
	protected final @Nullable InitializerParent<?> parent;
	protected final @Nullable EntityInitializer<InitializerData> owningEntityInitializer;
	protected final FetchOptions fetchOptions;

	/**
	 * refers to the collection's container value - which collection-key?
	 */
	protected final @Nullable DomainResultAssembler<?> collectionKeyResultAssembler;

	public static class CollectionInitializerData extends InitializerData {
		// per-row state
		protected @Nullable Object collectionKeyValue;
		protected @Nullable CollectionKey collectionKey;
		protected @Nullable Set<PersistentCollection<?>> nonLazyCollections;

		public CollectionInitializerData(RowProcessingState rowProcessingState) {
			super( rowProcessingState );
		}

		public @Nullable PersistentCollection<?> getCollectionInstance() {
			return (PersistentCollection<?>) getInstance();
		}

		public void setCollectionInstance(@Nullable PersistentCollection<?> collectionInstance) {
			setInstance( collectionInstance );
		}
	}

	protected AbstractCollectionInitializer(
			NavigablePath collectionPath,
			PluralAttributeMapping collectionAttributeMapping,
			@Nullable InitializerParent<?> parent,
			@Nullable DomainResult<?> collectionKeyResult,
			boolean isResultInitializer,
			FetchOptions fetchOptions,
			AssemblerCreationState creationState) {
		super( creationState );
		this.collectionPath = collectionPath;
		this.collectionAttributeMapping = collectionAttributeMapping;
		this.keyTypeForEqualsHashCode =
				collectionAttributeMapping.getCollectionDescriptor()
						.getKeyType().getTypeForEqualsHashCode();
		this.isResultInitializer = isResultInitializer;
		this.parent = parent;
		this.fetchOptions = fetchOptions;
		//noinspection unchecked
		this.owningEntityInitializer =
				(EntityInitializer<InitializerData>)
						Initializer.findOwningEntityInitializer( parent );
		this.collectionKeyResultAssembler = collectionKeyResult == null
				? null
				: collectionKeyResult.createResultAssembler( this, creationState );
	}

	@Override
	protected InitializerData createInitializerData(RowProcessingState rowProcessingState) {
		return new CollectionInitializerData( rowProcessingState );
	}

	@Override
	public void resolveKey(Data data) {
		if ( data.getState() != State.UNINITIALIZED ) {
			// already resolved
			return;
		}
		data.setState( State.KEY_RESOLVED );
		data.collectionKeyValue = null;
		if ( collectionKeyResultAssembler != null ) {
			//noinspection unchecked
			final Initializer<InitializerData> initializer =
					(Initializer<InitializerData>)
							collectionKeyResultAssembler.getInitializer();
			final RowProcessingState rowProcessingState = data.getRowProcessingState();
			if ( initializer != null ) {
				final InitializerData subData = initializer.getData( rowProcessingState );
				initializer.resolveKey( subData );
				if ( subData.getState() == State.MISSING ) {
					setMissing( data );
				}
				return;
			}
			data.collectionKeyValue = collectionKeyResultAssembler.assemble( rowProcessingState );
			if ( data.collectionKeyValue == null ) {
				setMissing( data );
			}
		}
	}

	@Override
	public void resolveState(Data data) {
		if ( collectionKeyResultAssembler != null ) {
			collectionKeyResultAssembler.resolveState( data.getRowProcessingState() );
		}
	}

	@Override
	public void resolveFromPreviousRow(Data data) {
		if ( data.getState() == State.UNINITIALIZED ) {
			if ( data.collectionKey == null ) {
				setMissing( data );
			}
			else {
				// A collection key can't contain collections, so no need to resolve the key
//				if ( collectionKeyResultAssembler != null ) {
//					final Initializer<?> initializer = collectionKeyResultAssembler.getInitializer();
//					if ( initializer != null ) {
//						initializer.resolveFromPreviousRow( data.getRowProcessingState() );
//					}
//				}
				data.setState( State.RESOLVED );
			}
		}
	}

	/**
	 * Performs the action at the changeset where this collection resolves. In an
	 * all-changesets session that is the changeset of the snapshot that owns it, so
	 * that each snapshot has its own collection, even one without history, and current
	 * state for a current owner. Without an owner, as in the load of the collection
	 * itself, it resolves where the load reads.
	 */
	protected void resolveAtOwnerChangeset(Data data, Runnable action) {
		OwnerChangeset.resolveAtOwnerChangeset( getParent(), true, data.getRowProcessingState(), action );
	}

	protected void setMissing(Data data) {
		data.setState( State.MISSING );
		data.collectionKey = null;
		data.collectionKeyValue = null;
		data.setCollectionInstance( null );
	}

	protected void resolveCollectionKey(Data data, boolean checkPreviousRow) {
		final var oldKey = data.collectionKey;
		final var oldCollectionInstance = data.getCollectionInstance();
		data.collectionKey = null;
		data.setCollectionInstance( null );

		final var rowProcessingState = data.getRowProcessingState();
		if ( data.collectionKeyValue == null ) {
			if ( collectionKeyResultAssembler == null ) {
				assert owningEntityInitializer != null;
				data.collectionKeyValue = owningEntityInitializer.getEntityIdentifier( rowProcessingState );
			}
			else {
				data.collectionKeyValue = collectionKeyResultAssembler.assemble( rowProcessingState );
			}
			if ( data.collectionKeyValue == null ) {
				data.setState( State.MISSING );
				data.collectionKey = null;
				data.setCollectionInstance( null );
				return;
			}
		}
		// A single-key collection load is restricted to the requested owner. The JDBC key
		// may have a different representation, for example padding of a CHAR column.
		if ( isResultInitializer && parent == null ) {
			final var requestedKey = rowProcessingState.getCollectionKey();
			if ( requestedKey != null
					&& requestedKey.getRole().equals( collectionAttributeMapping.getCollectionDescriptor().getRole() )
					&& Objects.equals( requestedKey.getChangesetId(), rowProcessingState.getLoadQueryInfluencers().getTemporalIdentifier() ) ) {
				data.collectionKeyValue = requestedKey.getKey();
			}
		}
		// Try to reuse the previous collection key and collection if possible
		if ( checkPreviousRow && oldKey != null && areKeysEqual( oldKey, data ) ) {
			data.collectionKey = oldKey;
			data.setCollectionInstance( oldCollectionInstance );
			data.setState( oldCollectionInstance == null ? State.MISSING : State.RESOLVED );
		}
		else {
			final var persister = collectionAttributeMapping.getCollectionDescriptor();
			final var session = rowProcessingState.getSession();
			data.collectionKey = session.generateCollectionKey( persister, data.collectionKeyValue );
			data.setState( State.KEY_RESOLVED );
		}
	}

	private boolean areKeysEqual(CollectionKey oldKey, Data data) {
		final var oldFk = oldKey.getKey();
		final var newFk = data.collectionKeyValue;
		final var sameFk = keyTypeForEqualsHashCode == null
				? oldFk.equals( newFk )
				: keyTypeForEqualsHashCode.isEqual( oldFk, newFk );
		if ( sameFk ) {
			final var currentTxId = data.getRowProcessingState()
					.getLoadQueryInfluencers().getTemporalIdentifier();
			return Objects.equals( oldKey.getChangesetId(), currentTxId );
		}
		else {
			return false;
		}
	}

	PersistentCollection<?> getCollection(CollectionInitializerData data, Object instance) {
		return collectionAttributeMapping.getCollectionDescriptor().isArray()
				? data.getRowProcessingState().getSession().getPersistenceContextInternal()
						.getCollectionHolder( instance )
				: (PersistentCollection<?>) instance;
	}

	@Override
	protected void forEachSubInitializer(BiConsumer<Initializer<?>, RowProcessingState> consumer, InitializerData data) {
		if ( collectionKeyResultAssembler != null ) {
			final var initializer = collectionKeyResultAssembler.getInitializer();
			if ( initializer != null ) {
				consumer.accept( initializer, data.getRowProcessingState() );
			}
		}
	}

	@Override
	public @Nullable PersistentCollection<?> getCollectionInstance(Data data) {
		return data.getState() == State.UNINITIALIZED || data.getState() == State.MISSING
				? null
				: data.getCollectionInstance();
	}

	@Override
	public NavigablePath getNavigablePath() {
		return collectionPath;
	}

	public PluralAttributeMapping getCollectionAttributeMapping() {
		return collectionAttributeMapping;
	}

	@Override
	public PluralAttributeMapping getInitializedPart() {
		return getCollectionAttributeMapping();
	}

	@Override
	public @Nullable InitializerParent<?> getParent() {
		return parent;
	}

	@Override
	public FetchOptions getFetchOptions() {
		return fetchOptions;
	}

	protected void withFetchOptions(SharedSessionContractImplementor session, Supplier<?> action) {
		session.getLoadQueryInfluencers()
				.withFetchOptions( session, fetchOptions, action );
	}

	@Override
	public boolean deferAssignment(RowProcessingState rowProcessingState, Consumer<Object> assignment) {
		final var data = getData( rowProcessingState );
		final var collection = getCollectionInstance( data );
		if ( collection == null || collection.wasInitialized() ) {
			return false;
		}
		if ( collection.isInitializing() ) {
			final var loadingEntry = rowProcessingState.getSession().getPersistenceContextInternal()
					.getLoadContexts().findLoadingCollectionEntry( data.collectionKey );
			if ( loadingEntry != null ) {
				loadingEntry.registerCompletionAction( () -> assignment.accept( collection.getValue() ) );
				return true;
			}
		}
		else if ( isEager() ) {
			final var session = rowProcessingState.getSession();
			rowProcessingState.getJdbcValuesSourceProcessingState().registerCollectionAssignment( () -> {
				withFetchOptions( session, () -> {
					collection.forceInitialization();
					return null;
				} );
				assignment.accept( collection.getValue() );
			} );
			return true;
		}
		return false;
	}

	@Override
	public boolean isPartOfKey() {
		// A collection can never be part of a key
		return false;
	}

	@Override
	public boolean isEager() {
		return true;
	}

	@Override
	public boolean hasLazySubInitializers() {
		return true;
	}

	@Override
	public boolean isResultInitializer() {
		return isResultInitializer;
	}

	boolean isReadOnly(
			CollectionKey collectionKey,
			RowProcessingState rowProcessingState,
			SharedSessionContractImplementor session) {
		if ( collectionKey.isTemporal() ) {
			return true;
		}
		else {
			final Boolean readOnly = rowProcessingState.getQueryOptions().isReadOnly();
			return readOnly == null ? session.isDefaultReadOnly() : readOnly;
		}
	}

}
