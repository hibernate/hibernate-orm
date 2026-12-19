package org.hibernate.sql.results.graph.collection.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

import org.hibernate.AssertionFailure;
import org.hibernate.LockMode;
import org.hibernate.collection.spi.PersistentBag;
import org.hibernate.collection.spi.PersistentIdentifierBag;
import org.hibernate.engine.spi.FetchOptions;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.results.graph.AssemblerCreationState;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.DomainResultAssembler;
import org.hibernate.sql.results.graph.Fetch;
import org.hibernate.sql.results.graph.Initializer;
import org.hibernate.sql.results.graph.InitializerData;
import org.hibernate.sql.results.graph.InitializerParent;
import org.hibernate.sql.results.graph.basic.BasicResultAssembler;
import org.hibernate.sql.results.graph.entity.EntityInitializer;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;

import jakarta.annotation.Nullable;

import static org.hibernate.internal.log.LoggingHelper.toLoggableString;

/**
 * Initializer for both {@link PersistentBag} and {@link PersistentIdentifierBag}
 * collections
 *
 * @author Steve Ebersole
 */
public class BagInitializer extends AbstractImmediateCollectionInitializer<AbstractImmediateCollectionInitializer.ImmediateCollectionInitializerData> {

	private static final Object EMPTY_ROW = new Object();

	private final DomainResultAssembler<?> elementAssembler;
	private final DomainResultAssembler<?> collectionIdAssembler;
	private final @Nullable EntityInitializer<?> resultEntity;
	private @Nullable CollectionRow[] collectionRows;

	private record CollectionRow(
			@Nullable AbstractImmediateCollectionInitializer<?> nestedCollection,
			DomainResultAssembler<?> key,
			int position
	) {}

	public BagInitializer(
			NavigablePath navigablePath,
			PluralAttributeMapping bagDescriptor,
			InitializerParent<?> parent,
			LockMode lockMode,
			DomainResult<?> collectionKeyResult,
			DomainResult<?> collectionValueKeyResult,
			boolean isResultInitializer,
			FetchOptions fetchOptions,
			AssemblerCreationState creationState,
			Fetch elementFetch,
			@Nullable Fetch collectionIdFetch) {
		super(
				navigablePath,
				bagDescriptor,
				parent,
				collectionKeyResult,
				collectionValueKeyResult,
				isResultInitializer,
				fetchOptions,
				creationState
		);
		resultEntity = findResultEntity();
		elementAssembler = elementFetch.createAssembler( this, creationState );
		collectionIdAssembler =
				collectionIdFetch == null
						? null
						: collectionIdFetch.createAssembler( this, creationState );
	}

	// A to-one fetch may reach the same bag owner from several results.
	// Only the first result for each owner should contribute bag elements.
	private @Nullable EntityInitializer<?> findResultEntity() {
		for ( var ancestor = parent; ancestor != null; ancestor = ancestor.getParent() ) {
			if ( ancestor.isResultInitializer() && ancestor != owningEntityInitializer ) {
				return ancestor.asEntityInitializer();
			}
		}
		return null;
	}

	@Override
	protected @Nullable DomainResultAssembler<?> getRowKeyAssembler() {
		return collectionIdAssembler;
	}

	/// A parallel fetch repeats the whole bag for each row of the other
	/// collection. A nested fetch repeats just the current bag element.
	public void resolveOtherCollectionKeys(Initializer<?>[] initializers) {
		final var rows = new ArrayList<CollectionRow>();
		for ( var initializer : initializers ) {
			if ( initializer instanceof AbstractImmediateCollectionInitializer<?> collection && collection != this ) {
				final var key = collection.getRowKeyAssembler();
				if ( key != null ) {
					final var nested = collectionPath.isParent( collection.getNavigablePath() ) ? collection : null;
					final var indexes = collection.shallowRowKeyIndexes;
					if ( indexes == null || indexes.length == 0 ) {
						rows.add( new CollectionRow( nested, key, -1 ) );
					}
					else {
						for ( int index : indexes ) {
							rows.add( new CollectionRow( nested, key, index ) );
						}
					}
				}
			}
		}
		if ( !rows.isEmpty() ) {
			collectionRows = rows.toArray( CollectionRow[]::new );
		}
	}

	@Override
	protected @Nullable Object getResultRowIdentifier(RowProcessingState rowProcessingState) {
		final var row = rowProcessingState.getResultRowIdentifier();
		return row == null && resultEntity != null ? resultEntity.getEntityKey( rowProcessingState ) : row;
	}

	private boolean acceptRow(ImmediateCollectionInitializerData data) {
		final var state = data.getRowProcessingState();
		for ( int i = 0; i < collectionRows.length; i++ ) {
			final var row = collectionRows[i];
			final var nested = row.nestedCollection;
			final var instance = nested == null ? null : nested.getCollectionInstance( state );
			if ( nested != null && instance == null ) {
				// A missing to-one or an empty outer join contributes just one row.
				continue;
			}
			final var key = row.position < 0 ? rowKey( row.key, state ) : state.getJdbcValue( row.position );
			if ( !data.responsibility.acceptCollectionRow(
					i,
					collectionRows.length,
					instance,
					key == null ? EMPTY_ROW : key
			) ) {
				return false;
			}
		}
		return true;
	}

	private static @Nullable Object rowKey(
			DomainResultAssembler<?> assembler,
			RowProcessingState rowProcessingState) {
		if ( assembler instanceof BasicResultAssembler<?> basic ) {
			return basic.extractRawValue( rowProcessingState );
		}
		final var initializer = assembler.getInitializer();
		// A null association can leave an initializer holding the key of a previous row.
		if ( initializer != null && initializer.getData( rowProcessingState ).getState() == State.UNINITIALIZED ) {
			return null;
		}
		else if ( initializer instanceof EntityInitializer<?> entity ) {
			return entity.getEntityKey( rowProcessingState );
		}
		else {
			return assembler.assemble( rowProcessingState );
		}
	}

	@Override
	protected void forEachSubInitializer(BiConsumer<Initializer<?>, RowProcessingState> consumer, InitializerData data) {
		super.forEachSubInitializer( consumer, data );
		final var initializer = elementAssembler.getInitializer();
		if ( initializer != null ) {
			consumer.accept( initializer, data.getRowProcessingState() );
		}
	}

	@Override
	public void resolveState(ImmediateCollectionInitializerData data) {
		super.resolveState( data );
		if ( collectionIdAssembler != null ) {
			collectionIdAssembler.resolveState( data.getRowProcessingState() );
		}
	}

	@Override
	protected void readCollectionRow(ImmediateCollectionInitializerData data, List<Object> loadingState) {
		final var rowProcessingState = data.getRowProcessingState();
		if ( collectionRows != null && !acceptRow( data ) ) {
			return;
		}
		if ( collectionIdAssembler != null ) {
			final Object collectionId = collectionIdAssembler.assemble( rowProcessingState );
			if ( collectionId != null ) {
				final Object element = elementAssembler.assemble( rowProcessingState );
				if ( element != null ) {
					loadingState.add( new Object[] {collectionId, element} );
				}
				// otherwise, if element is null, then NotFoundAction must be IGNORE
			}
		}
		else {
			final Object element = elementAssembler.assemble( rowProcessingState );
			if ( element != null ) {
				// If element is null, then NotFoundAction must be IGNORE
				loadingState.add( element );
			}
		}
	}

	@Override
	protected void initializeSubInstancesFromParent(ImmediateCollectionInitializerData data) {
		final var initializer = elementAssembler.getInitializer();
		if ( initializer != null ) {
			final var rowProcessingState = data.getRowProcessingState();
			final var persistentCollection = getCollectionInstance( data );
			assert persistentCollection != null;
			if ( persistentCollection instanceof PersistentBag<?> bag ) {
				for ( Object element : bag ) {
					initializer.initializeInstanceFromParent( element, rowProcessingState );
				}
			}
			else if ( persistentCollection instanceof PersistentIdentifierBag<?> idbag ) {
				for ( Object element : idbag ) {
					initializer.initializeInstanceFromParent( element, rowProcessingState );
				}
			}
			else {
				throw new AssertionFailure( "Unexpected collection type" );
			}
		}
	}

	@Override
	protected void resolveInstanceSubInitializers(ImmediateCollectionInitializerData data) {
		final var initializer = elementAssembler.getInitializer();
		if ( initializer != null ) {
			initializer.resolveKey( data.getRowProcessingState() );
		}
	}

	@Override
	public DomainResultAssembler<?> getIndexAssembler() {
		return null;
	}

	@Override
	public DomainResultAssembler<?> getElementAssembler() {
		return elementAssembler;
	}

	@Override
	public String toString() {
		return "BagInitializer(" + toLoggableString( getNavigablePath() ) + ")";
	}
}
