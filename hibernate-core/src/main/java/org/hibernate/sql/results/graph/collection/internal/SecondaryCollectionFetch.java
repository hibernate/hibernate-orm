package org.hibernate.sql.results.graph.collection.internal;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.function.Consumer;

import org.hibernate.collection.spi.PersistentCollection;
import org.hibernate.engine.spi.FetchOptions;
import org.hibernate.loader.ast.internal.CollectionLoaderSelectedKeys;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.results.graph.AssemblerCreationState;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.FetchParent;
import org.hibernate.sql.results.graph.InitializerParent;
import org.hibernate.sql.results.graph.collection.CollectionInitializer;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;

import static java.util.Collections.newSetFromMap;
import static org.hibernate.event.internal.DefaultInitializeCollectionEventListener.handlePotentiallyEmptyCollection;

/// A collection fetch initialized in bulk after materializing the source rows on Sybase.
/// Its loader retains the requested fetch subtree and initializes the collection
/// before the result is delivered, without multiplying its elements by query rows.
public class SecondaryCollectionFetch extends SelectEagerCollectionFetch {
	private final DomainResult<?> collectionKeyResult;
	private final CollectionLoaderSelectedKeys loader;

	public SecondaryCollectionFetch(
			NavigablePath path,
			PluralAttributeMapping attribute,
			DomainResult<?> collectionKeyResult,
			FetchParent parent,
			FetchOptions options,
			CollectionLoaderSelectedKeys loader
	) {
		super( path, attribute, collectionKeyResult, parent, options );
		this.collectionKeyResult = collectionKeyResult;
		this.loader = loader;
	}

	@Override
	public boolean isCollectionFetch() {
		// Retain the query's collection-fetch scrolling policy even though its
		// collection rows are now obtained by a separate statement.
		return true;
	}

	@Override
	public CollectionInitializer<?> createInitializer(InitializerParent<?> parent, AssemblerCreationState state) {
		return new SecondaryCollectionInitializer(
				getNavigablePath(),
				getFetchedMapping(),
				parent,
				collectionKeyResult,
				getFetchOptions(),
				state,
				loader
		);
	}

	private static class SecondaryCollectionInitializer extends SelectEagerCollectionInitializer {
		private final CollectionLoaderSelectedKeys loader;

		SecondaryCollectionInitializer(
				NavigablePath path,
				PluralAttributeMapping attribute,
				InitializerParent<?> parent,
				DomainResult<?> keyResult,
				FetchOptions options,
				AssemblerCreationState state,
				CollectionLoaderSelectedKeys loader
		) {
			super( path, attribute, parent, keyResult, options, state );
			this.loader = loader;
		}

		private static class SecondaryCollectionData extends CollectionInitializerData {
			final Set<PersistentCollection<?>> scheduled = newSetFromMap( new IdentityHashMap<>() );

			SecondaryCollectionData(RowProcessingState row) {
				super( row );
			}
		}

		@Override
		protected CollectionInitializerData createInitializerData(RowProcessingState row) {
			return new SecondaryCollectionData( row );
		}

		@Override
		public void resolveInstance(CollectionInitializerData data) {
			super.resolveInstance( data );
			scheduleCollection( data );
		}

		@Override
		public void resolveInstance(Object instance, CollectionInitializerData data) {
			super.resolveInstance( instance, data );
			scheduleCollection( data );
		}

		private void scheduleCollection(CollectionInitializerData data) {
			final var collection = data.getCollectionInstance();
			if ( collection != null ) {
				addNonLazyCollection( data, collection );
			}
		}

		@Override
		protected void addNonLazyCollection(CollectionInitializerData data, PersistentCollection<?> collection) {
			final var scheduled = ( (SecondaryCollectionData) data ).scheduled;
			final boolean first = scheduled.isEmpty();
			if ( scheduled.add( collection ) && first ) {
				final var row = data.getRowProcessingState();
				row.getJdbcValuesSourceProcessingState().registerCollectionAssignment( () -> {
					initializeScheduledCollections( data );
				} );
			}
		}

		private void initializeScheduledCollections(CollectionInitializerData data) {
			final var scheduled = ( (SecondaryCollectionData) data ).scheduled;
			if ( !scheduled.isEmpty() ) {
				final var collections = new ArrayList<>( scheduled );
				scheduled.clear();
				final var session = data.getRowProcessingState().getSession();
				withFetchOptions( session, () -> {
					loader.load( collections, session );
					for ( var collection : collections ) {
						handlePotentiallyEmptyCollection(
								collection,
								session.getPersistenceContextInternal(),
								collection.getKey(),
								getInitializingCollectionDescriptor()
						);
					}
					return null;
				} );
			}
		}

		@Override
		public boolean deferAssignment(RowProcessingState row, Consumer<Object> assignment) {
			final var collection = getCollectionInstance( getData( row ) );
			if ( collection != null && !collection.wasInitialized() && !collection.isInitializing() ) {
				row.getJdbcValuesSourceProcessingState().registerCollectionAssignment( () -> {
					initializeScheduledCollections( getData( row ) );
					assignment.accept( collection.getValue() );
				} );
				return true;
			}
			return super.deferAssignment( row, assignment );
		}

		@Override
		public void initializeInstanceFromParent(Object parentInstance, CollectionInitializerData data) {
			final var instance = getInitializedPart().getValue( parentInstance );
			if ( instance == null ) {
				setMissing( data );
			}
			else {
				final var collection = getCollection( data, instance );
				data.setState( State.INITIALIZED );
				data.setCollectionInstance( collection );
				addNonLazyCollection( data, collection );
			}
		}
	}
}
