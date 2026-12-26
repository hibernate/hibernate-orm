package org.hibernate.query.sqm.internal;

import jakarta.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.hibernate.LockOptions;
import org.hibernate.engine.spi.LoadQueryInfluencers;
import org.hibernate.internal.FilterImpl;
import org.hibernate.query.spi.QueryInterpretationCache;
import org.hibernate.query.spi.QueryParameterBinding;
import org.hibernate.query.sqm.spi.InterpretationsKeySource;
import org.hibernate.query.sqm.spi.SqmBindableType;
import org.hibernate.query.sqm.tree.spi.SqmStatement;
import org.hibernate.type.BasicType;
import org.hibernate.type.BindableType;

import static org.hibernate.persister.filter.internal.FilterHelper.getParameterListSize;
import static org.hibernate.query.sqm.internal.SqmUtil.getExpandedSize;


/**
 * @author Steve Ebersole
 */
public final class SqmInterpretationsKey implements QueryInterpretationCache.Key {

	public static SqmInterpretationsKey createInterpretationsKey(InterpretationsKeySource keySource) {
		return createInterpretationsKey( keySource, keySource.getQueryOptions().getLockOptions() );
	}

	public static SqmInterpretationsKey createInterpretationsKey(InterpretationsKeySource keySource, LockOptions lockOptions) {
		final var boundCollections = isCacheable( keySource ) ? boundCollections( keySource ) : null;
		if ( boundCollections != null ) {
			final Object query = keySource.getQueryStringCacheKey();
			final var influencers = keySource.getLoadQueryInfluencers();
			final var filterParameterListSizes = filterParameterListSizes( influencers );
			final int queryHashCode =
					query instanceof SqmStatement<?> statement
							? statement.cacheHashCode()
							: query.hashCode();
			return new SqmInterpretationsKey(
					query,
					keySource.unnamedParameterIndices(),
					31 * ( 31 * queryHashCode + filterParameterListSizes.hashCode() ) + boundCollections.hashCode(),
					keySource.getResultType(),
					keySource.getQueryOptions().hasLimit(),
					keySource.getQueryOptions().getTupleTransformer() != null,
					lockOptions,
					memoryEfficientDefensiveSetCopy( influencers.getEnabledFetchProfileNames() ),
					filterParameterListSizes,
					boundCollections,
					influencers.getTemporalIdentifier() != null,
					influencers.isAllRevisions(),
					influencers.isAllChangesetsSession()
			);
		}
		else {
			return null;
		}
	}

	@Nullable
	private static List<BoundCollection> boundCollections(InterpretationsKeySource keySource) {
		if ( !keySource.hasMultiValuedParameterBindingsChecker().getAsBoolean() ) {
			return List.of();
		}
		final var factory = keySource.getLoadQueryInfluencers().getSessionFactory();
		final List<BoundCollection> collections = new ArrayList<>();
		keySource.getQueryParameterBindings().visitBindings( (parameter, binding) -> {
			if ( parameter.allowsMultiValuedBinding() ) {
				collections.add( isTranslatedBySizeAndType( binding )
						? new BoundCollection( getExpandedSize( binding, factory ), binding.getBindType() )
						: null );
			}
		} );
		return collections.contains( null ) ? null : collections;
	}

	private static boolean isTranslatedBySizeAndType(QueryParameterBinding<?> binding) {
		return binding.isMultiValued()
			&& binding.getBindType() instanceof SqmBindableType<?> bindType
			&& bindType.getSqmType() instanceof BasicType<?> basicType
			&& !isCastToSizeOfValue( basicType );
	}

	private static boolean isCastToSizeOfValue(BasicType<?> basicType) {
		return basicType.getJdbcType().isDecimal();
	}

	private record BoundCollection(int expandedSize, BindableType<?> type) {
	}

	private static Map<String, Map<String, Integer>> filterParameterListSizes(LoadQueryInfluencers influencers) {
		if ( !influencers.hasEnabledFilters() ) {
			return Map.of();
		}
		final var filterSizes = new HashMap<String, Map<String, Integer>>();
		for ( var filter : influencers.getEnabledFilters().values() ) {
			final var definition = ((FilterImpl) filter).getFilterDefinition();
			final var parameterSizes = new HashMap<String, Integer>();
			for ( var parameterName : definition.getParameterNames() ) {
				final var value = filter.getParameterValue( parameterName );
				final int size = getParameterListSize( value, definition.getParameterJdbcMapping( parameterName ) );
				if ( size >= 0 ) {
					parameterSizes.put( parameterName, size );
				}
			}
			// An empty map still records the enabled filter, including filters without parameters.
			// An absent parameter is scalar, distinct from an expanded list of one element.
			filterSizes.put( filter.getName(), Map.copyOf( parameterSizes ) );
		}
		return Map.copyOf( filterSizes );
	}

	private static Collection<String> memoryEfficientDefensiveSetCopy(final Set<String> set) {
		if ( set == null ) {
			return null;
		}
		else {
			return switch ( set.size() ) {
				case 0 -> null;
				case 1 -> Set.of( set.iterator().next() );
				case 2 -> {
					final var iterator = set.iterator();
					yield Set.of( iterator.next(), iterator.next() );
				}
				default -> Set.copyOf( set );
			};
		}
	}

	private static boolean isCacheable(InterpretationsKeySource keySource) {
		assert keySource.getQueryOptions().getAppliedGraph() != null;

		// for now at least, skip caching Criteria-based plans
		// - especially wrt parameters atm; this works with HQL because the
		// parameters are part of the query string; with Criteria, they're not.
		return keySource.isQueryPlanCacheable()
			&& keySource.getQueryOptions().isLimitInMemoryEnabled() != Boolean.TRUE
				// At the moment we cannot cache query plan if it has an entity graph
			&& keySource.getQueryOptions().getAppliedGraph().getSemantic() == null;
	}

	public static QueryInterpretationCache.Key generateNonSelectKey(InterpretationsKeySource keyDetails) {
		// todo (6.0) : do we want to cache non-select plans?  If so, what requirements?
		//		- very minimum is that it be a "simple" (non-multi-table) statement
		//
		// for now... no caching of non-select plans
		return null;
	}

	private final Object query;
	@Nullable
	private final int[] unnamedParameterIndices;
	private final Class<?> resultType;
	// Collection fetch pagination may move the limit into a derived table.
	private final boolean hasLimit;
	// A tuple transformer may require numbering rows before profile collection joins.
	private final boolean hasTupleTransformer;
	private final LockOptions lockOptions;
	private final Collection<String> enabledFetchProfiles;
	private final Map<String, Map<String, Integer>> filterParameterListSizes;
	private final List<BoundCollection> boundCollections;
	private final boolean historical;
	// an all-revisions query reads every revision, so it needs its own plan
	private final boolean allRevisions;
	// an all-changesets session reads associations of current state as current
	private final boolean allChangesetsSession;
	private final int hashCode;

	private SqmInterpretationsKey(
			Object query,
			@Nullable int[] unnamedParameterIndices,
			int hashCode,
			Class<?> resultType,
			boolean hasLimit,
			boolean hasTupleTransformer,
			LockOptions lockOptions,
			Collection<String> enabledFetchProfiles,
			Map<String, Map<String, Integer>> filterParameterListSizes,
			List<BoundCollection> boundCollections,
			boolean historical,
			boolean allRevisions,
			boolean allChangesetsSession
	) {
		this.historical = historical;
		this.allRevisions = allRevisions;
		this.allChangesetsSession = allChangesetsSession;
		assert query.getClass() == String.class || query instanceof SqmStatement<?>;
		this.query = query;
		this.unnamedParameterIndices = unnamedParameterIndices;
		this.hashCode = hashCode;
		this.resultType = resultType;
		this.hasLimit = hasLimit;
		this.hasTupleTransformer = hasTupleTransformer;
		this.lockOptions = lockOptions;
		this.enabledFetchProfiles = enabledFetchProfiles;
		this.filterParameterListSizes = filterParameterListSizes;
		this.boundCollections = boundCollections;
	}

	@Override
	public QueryInterpretationCache.Key prepareForStore() {
		return new SqmInterpretationsKey(
				query,
				unnamedParameterIndices,
				hashCode,
				resultType,
				hasLimit,
				hasTupleTransformer,
				// Since lock options might be mutable, we need a copy for the cache key
				lockOptions.makeDefensiveCopy(),
				enabledFetchProfiles,
				filterParameterListSizes,
				boundCollections,
				historical,
				allRevisions,
				allChangesetsSession
		);
	}

	@Override
	public String getQueryString() {
		return query instanceof String ? (String) query : null;
	}

	@Override
	public boolean equals(Object other) {
		if ( this == other ) {
			return true;
		}
		if ( !(other instanceof SqmInterpretationsKey that)) {
			return false;
		}
		return this.hashCode == that.hashCode //check this first as some other checks are expensive
			&& ( query.getClass() == String.class
				? query.equals( that.query )
				: ((SqmStatement<?>) query).isCompatible( that.query ) )
			&& Arrays.equals( this.unnamedParameterIndices, that.unnamedParameterIndices )
			&& Objects.equals( this.resultType, that.resultType )
			&& this.hasLimit == that.hasLimit
			&& this.hasTupleTransformer == that.hasTupleTransformer
			&& Objects.equals( this.lockOptions, that.lockOptions )
			&& Objects.equals( this.enabledFetchProfiles, that.enabledFetchProfiles )
			&& this.filterParameterListSizes.equals( that.filterParameterListSizes )
			&& this.boundCollections.equals( that.boundCollections )
			&& this.historical == that.historical
			&& this.allRevisions == that.allRevisions
			&& this.allChangesetsSession == that.allChangesetsSession;
	}

	@Override
	public int hashCode() {
		return hashCode;
	}

	@Override
	public String toString() {
		return query.toString() + (resultType != null ? " : " + resultType.getSimpleName() : "");
	}
}
