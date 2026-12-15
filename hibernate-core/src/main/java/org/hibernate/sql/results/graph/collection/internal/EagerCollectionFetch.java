package org.hibernate.sql.results.graph.collection.internal;

import java.util.BitSet;

import org.hibernate.collection.spi.CollectionInitializerProducer;
import org.hibernate.collection.spi.CollectionSemantics;
import org.hibernate.engine.FetchTiming;
import org.hibernate.engine.spi.FetchOptions;
import org.hibernate.metamodel.mapping.CollectionPart;
import org.hibernate.metamodel.mapping.ForeignKeyDescriptor;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.creation.FromClauseAccess;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.results.graph.AssemblerCreationState;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.DomainResultCreationState;
import org.hibernate.sql.results.graph.Fetch;
import org.hibernate.sql.results.graph.FetchParent;
import org.hibernate.sql.results.graph.Fetchable;
import org.hibernate.sql.results.graph.InitializerParent;
import org.hibernate.sql.results.graph.collection.CollectionInitializer;
import org.hibernate.sql.results.graph.entity.internal.EntityFetchJoinedImpl;
import org.hibernate.type.descriptor.java.JavaType;

import jakarta.annotation.Nullable;

/**
 * @author Steve Ebersole
 */
public class EagerCollectionFetch extends CollectionFetch {
	private final @Nullable DomainResult<?> collectionKeyResult;
	private final DomainResult<?> collectionValueKeyResult;

	private final Fetch elementFetch;
	private final Fetch indexFetch;
	private final @Nullable int[] shallowRowKeyIndexes;

	private final org.hibernate.sql.results.graph.FetchList fetches;

	private final CollectionInitializerProducer initializerProducer;

	public EagerCollectionFetch(
			NavigablePath fetchedPath,
			PluralAttributeMapping fetchedAttribute,
			TableGroup collectionTableGroup,
			boolean needsCollectionKeyResult,
			FetchParent fetchParent,
			DomainResultCreationState creationState) {
		super(
				fetchedPath,
				fetchedAttribute,
				fetchParent,
				creationState.getFetchOptions( fetchedPath )
		);

		final FromClauseAccess fromClauseAccess = creationState.getSqlAstCreationState().getFromClauseAccess();
		final NavigablePath parentPath = fetchedPath.getParent();
		final TableGroup parentTableGroup = fromClauseAccess.findTableGroup( parentPath );


		// NOTE :
		// 		`collectionKeyResult` = fk target-side
		//		`collectionValueKeyResult` = fk key-side

		// 3 cases:
		//
		//		#1 - one-to-many : Teacher#students
		//			teacher( id ), student( id, teacher_fk )
		//
		//			student.teacher_fk -> teacher.id
		//
		//			referring : student.teacher_fk
		//			target : teacher.id
		//
		//		#2 - many-to-many : Teacher#skills
		//			teacher( id ), skill( id ), teacher_skill( teacher_fk, skill_id )
		//
		//			teacher_skill.skill_id -> skill.id
		//			teacher_skill.teacher_fk -> teacher.id
		//
		//			referring : teacher_skill.teacher_fk
		//			target : teacher.id
		//
		//		#3 - element-collection : Teacher#nickNames
		//			teacher( id ), teacher_nicks( teacher_fk, nick )
		//
		//			teacher_nicks.teacher_fk -> teacher.id
		//
		//			referring : teacher_nicks.teacher_fk
		//			target : teacher.id

		final ForeignKeyDescriptor keyDescriptor = fetchedAttribute.getKeyDescriptor();
		// The collection key must be fetched from the side of the declaring type of the attribute
		// So that this is guaranteed to be not-null
		if ( needsCollectionKeyResult ) {
			collectionKeyResult = keyDescriptor.createTargetDomainResult(
					fetchedPath,
					parentTableGroup,
					fetchParent,
					creationState
			);
		}
		else {
			collectionKeyResult = null;
		}
		// The collection is always the target side
		collectionValueKeyResult = keyDescriptor.createKeyDomainResult(
				fetchedPath,
				collectionTableGroup,
				ForeignKeyDescriptor.Nature.TARGET,
				fetchParent,
				creationState
		);

		final var fetchOptions = creationState.getFetchOptions( fetchedPath );
		final var nestedFetchOptions = FetchOptions.of(
				fetchOptions.cacheStoreMode(),
				fetchOptions.cacheRetrieveMode(),
				null
		);
		if ( nestedFetchOptions.hasOptions() ) {
			creationState.registerFetchOptions(
					fetchedPath.append( CollectionPart.Nature.ELEMENT.getName() ),
					nestedFetchOptions
			);
			if ( fetchedAttribute.getIndexDescriptor() != null ) {
				creationState.registerFetchOptions(
						fetchedPath.append( CollectionPart.Nature.INDEX.getName() ),
						nestedFetchOptions
				);
			}
		}

		fetches = creationState.visitFetches( this );
		if ( fetchedAttribute.getIndexDescriptor() != null ) {
			assert fetches.size() == 2;
			indexFetch = fetches.get( fetchedAttribute.getIndexDescriptor() );
			elementFetch = fetches.get( fetchedAttribute.getElementDescriptor() );
		}
		else {
			if ( !fetches.isEmpty() ) { // might be empty due to fetch depth limit
				assert fetches.size() == 1;
				indexFetch = null;
				elementFetch = fetches.get( fetchedAttribute.getElementDescriptor() );
			}
			else {
				indexFetch = null;
				elementFetch = null;
			}
		}

		final CollectionSemantics<?, ?> collectionSemantics = getFetchedMapping().getCollectionDescriptor().getCollectionSemantics();
		initializerProducer = collectionSemantics.createInitializerProducer(
				fetchedPath,
				fetchedAttribute,
				fetchParent,
				true,
				null,
				indexFetch,
				elementFetch,
				creationState
		);
		shallowRowKeyIndexes = fetchedAttribute.getCollectionDescriptor().useShallowQueryCacheLayout()
				? rowKeyIndexes()
				: null;
	}

	// The collection id is fetched separately from the index and element.
	private @Nullable Fetch getCollectionIdFetch() {
		return initializerProducer instanceof BagInitializerProducer bag ? bag.getCollectionIdFetch() : null;
	}

	@Override
	public NavigablePath resolveNavigablePath(Fetchable fetchable) {
		// Only CollectionPart is possible here
		return getNavigablePath().append( fetchable.getFetchableName() );
	}

	@Override
	public CollectionInitializer<?> createInitializer(InitializerParent<?> parent, AssemblerCreationState creationState) {
		final var initializer = initializerProducer.produceInitializer(
				getNavigablePath(),
				getFetchedMapping(),
				parent,
				null,
				collectionKeyResult,
				collectionValueKeyResult,
				false,
				getFetchOptions(),
				creationState
		);
		if ( initializer instanceof AbstractImmediateCollectionInitializer<?> collection ) {
			collection.shallowRowKeyIndexes = shallowRowKeyIndexes;
		}
		return initializer;
	}

	@Override
	public FetchTiming getTiming() {
		return FetchTiming.IMMEDIATE;
	}

	@Override
	public boolean hasTableGroup() {
		return true;
	}

	@Override
	public boolean isCollectionFetch() {
		return true;
	}

	@Override
	public org.hibernate.sql.results.graph.FetchList getFetches() {
		return fetches;
	}

	@Override
	public Fetch findFetch(Fetchable fetchable) {
		if ( CollectionPart.Nature.ELEMENT.getName().equals( fetchable.getFetchableName() ) ) {
			return elementFetch;
		}
		else if ( CollectionPart.Nature.INDEX.getName().equals( fetchable.getFetchableName() ) ) {
			return indexFetch;
		}
		else {
			throw new IllegalArgumentException(
					"Unknown fetchable [" + getFetchedMapping().getCollectionDescriptor().getRole() +
							" -> " + fetchable.getFetchableName() + "]"
			);
		}
	}

	@Override
	public boolean hasJoinFetches() {
		// This is already a fetch, so this line should actually never be hit
		return true;
	}

	@Override
	public boolean containsCollectionFetches() {
		// This is already a collection fetch, so this line should actually never be hit
		return true;
	}

	@Override
	public int getCollectionFetchesCount() {
		return 1 + super.getCollectionFetchesCount();
	}

	@Override
	public JavaType<?> getResultJavaType() {
		return getFetchedMapping().getJavaType();
	}

	@Override
	public FetchParent asFetchParent() {
		return this;
	}

	/// A cached bag needs to distinguish rows of the other joined collections,
	/// even when their elements are loaded from the second-level cache.
	private int[] rowKeyIndexes() {
		var key = getCollectionIdFetch();
		if ( key == null ) {
			key = indexFetch == null ? elementFetch : indexFetch;
		}
		final var indexes = new BitSet();
		if ( key instanceof EntityFetchJoinedImpl entity ) {
			final var identifier = entity.getEntityResult().getIdentifierFetch();
			if ( identifier != null ) {
				identifier.collectValueIndexesToCache( indexes );
			}
		}
		else if ( key != null ) {
			key.collectValueIndexesToCache( indexes );
		}
		return indexes.stream().toArray();
	}

	public void collectRowKeyIndexes(BitSet indexes) {
		if ( shallowRowKeyIndexes != null ) {
			for ( int index : shallowRowKeyIndexes ) {
				indexes.set( index );
			}
		}
	}

	@Override
	public void collectValueIndexesToCache(BitSet valueIndexes) {
		if ( collectionKeyResult != null ) {
			collectionKeyResult.collectValueIndexesToCache( valueIndexes );
		}
		if ( !getFetchedMapping().getCollectionDescriptor().useShallowQueryCacheLayout() ) {
			collectionValueKeyResult.collectValueIndexesToCache( valueIndexes );
			final var idFetch = getCollectionIdFetch();
			if ( idFetch != null ) {
				idFetch.collectValueIndexesToCache( valueIndexes );
			}
			for ( Fetch fetch : fetches ) {
				fetch.collectValueIndexesToCache( valueIndexes );
			}
		}
	}
}
