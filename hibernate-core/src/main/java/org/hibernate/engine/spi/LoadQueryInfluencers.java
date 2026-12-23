package org.hibernate.engine.spi;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;

import jakarta.annotation.Nonnull;
import jakarta.persistence.FetchType;
import org.hibernate.FetchMethod;
import org.hibernate.Filter;
import org.hibernate.Internal;
import org.hibernate.Session;
import org.hibernate.SessionCreationOption;
import org.hibernate.StatelessSession;
import org.hibernate.UnknownProfileException;
import org.hibernate.audit.AuditLog;
import org.hibernate.graph.GraphSemantic;
import org.hibernate.graph.spi.AppliedGraph;
import org.hibernate.graph.spi.GraphImplementor;
import org.hibernate.graph.spi.RootGraphImplementor;
import org.hibernate.internal.FilterImpl;
import org.hibernate.engine.creation.internal.SessionCreationOptions;
import org.hibernate.loader.ast.spi.CascadingFetchProfile;
import org.hibernate.metamodel.model.domain.EntityDomainType;
import org.hibernate.persister.collection.CollectionPersister;
import org.hibernate.persister.entity.EntityPersister;

import jakarta.annotation.Nullable;

import static java.util.Collections.emptyMap;
import static java.util.Collections.emptySet;
import static java.util.Collections.unmodifiableList;
import static java.util.Collections.unmodifiableSet;
import static org.hibernate.engine.FetchStyle.SUBSELECT;
import static org.hibernate.graph.spi.GraphHelper.appliesTo;

/**
 * Centralize all options which can influence the SQL query needed to load an
 * entity.  Currently, such influencers are defined as:<ul>
 * <li>filters</li>
 * <li>fetch profiles</li>
 * <li>internal fetch profile (merge profile, etc)</li>
 * </ul>
 *
 * @author Steve Ebersole
 */
public class LoadQueryInfluencers implements Serializable {

	@Nonnull
	private final SessionFactoryImplementor sessionFactory;

	@Nullable
	private CascadingFetchProfile enabledCascadingFetchProfile;

	@Nullable
	private CascadingFetchProfile suspendedCascadingFetchProfile;

	//Lazily initialized!
	@Nullable
	private HashSet<String> enabledFetchProfileNames;

	//Lazily initialized!
	//Note that ordering is important for cache keys
	@Nullable
	private TreeMap<String,Filter> enabledFilters;

	private boolean subselectFetchEnabled;

	private int batchSize;
	@Nonnull
	private FetchOptions fetchOptions = FetchOptions.NONE;

	@Nonnull
	private final EffectiveEntityGraph effectiveEntityGraph;

	@Nullable
	private List<Object> customOptions;

	@Nullable
	private Boolean readOnly;
	@Nullable
	private Object temporalIdentifier;
	private boolean allChangesetsSession;
	private transient boolean historyTables;

	public LoadQueryInfluencers(@Nonnull SessionFactoryImplementor sessionFactory) {
		this.sessionFactory = sessionFactory;
		batchSize = sessionFactory.getSessionFactoryOptions().getDefaultBatchFetchSize();
		subselectFetchEnabled = sessionFactory.getSessionFactoryOptions().isSubselectFetchEnabled();
		effectiveEntityGraph = new EffectiveEntityGraph();
		customOptions = null;
	}

	public LoadQueryInfluencers(
			@Nonnull SessionFactoryImplementor sessionFactory,
			@Nonnull SessionCreationOptions options) {
		this.sessionFactory = sessionFactory;
		batchSize = options.getDefaultBatchFetchSize();
		subselectFetchEnabled = options.isSubselectFetchEnabled();
		effectiveEntityGraph = new EffectiveEntityGraph();
		temporalIdentifier = options.getTemporalIdentifier();
		allChangesetsSession = temporalIdentifier == AuditLog.ALL_CHANGESETS;

		final var customOptions = options.getCustomOptions();
		this.customOptions = customOptions.isEmpty() ? null : new ArrayList<>( customOptions );

		for ( var filterDefinition : sessionFactory.getAutoEnabledFilters() ) {
			final var filter = new FilterImpl( filterDefinition );
			if ( enabledFilters == null ) {
				enabledFilters = new TreeMap<>();
			}
			enabledFilters.put( filterDefinition.getFilterName(), filter );
		}
		for ( var enabledFilterOption : options.getEnabledFilterOptions() ) {
			enableFilter( enabledFilterOption );
		}
	}

	@Nonnull
	public EffectiveEntityGraph applyEntityGraph(RootGraphImplementor<?> rootGraph, GraphSemantic graphSemantic) {
		final var effectiveEntityGraph = getEffectiveEntityGraph();
		if ( graphSemantic != null ) {
			if ( rootGraph == null ) {
				throw new IllegalArgumentException( "Graph semantic specified, but no RootGraph was supplied" );
			}
			effectiveEntityGraph.applyGraph( rootGraph, graphSemantic );
		}
		return effectiveEntityGraph;
	}

	@Nonnull
	public SessionFactoryImplementor getSessionFactory() {
		return sessionFactory;
	}

	@Nullable
	public Object getTemporalIdentifier() {
		return temporalIdentifier;
	}

	/**
	 * The custom option of the given type which was specified when the session
	 * was created or added later via {@link Session#addOption},
	 * or {@link StatelessSession#addOption}, but which is not
	 * interpreted by Hibernate itself, or
	 * {@code null} if there is no such option. Such options may be used to
	 * pass information to extensions, for example, to a custom
	 * {@linkplain org.hibernate.persister.state.spi.StateManagement state
	 * management strategy}.
	 *
	 * @param type The type of the option
	 *
	 * @since 8.0
	 */
	@Nullable
	public <T> T getCustomOption(@Nonnull Class<T> type) {
		if ( customOptions != null ) {
			for ( var option : customOptions ) {
				if ( type.isInstance( option ) ) {
					return type.cast( option );
				}
			}
		}
		return null;
	}

	/**
	 * Add a custom option, replacing any existing option of the same concrete type.
	 *
	 * @see #getCustomOption(Class)
	 * @since 8.1
	 */
	public void addCustomOption(@Nonnull Object option) {
		if ( customOptions == null ) {
			customOptions = new ArrayList<>();
		}
		customOptions.removeIf( existing -> existing.getClass() == option.getClass() );
		customOptions.add( option );
	}

	/**
	 * An unmodifiable view of the custom options of this session.
	 *
	 * @see #getCustomOption(Class)
	 * @since 8.1
	 */
	@Nonnull
	public List<Object> getCustomOptions() {
		return customOptions == null ? List.of() : unmodifiableList( customOptions );
	}

	/**
	 * Set the changeset the session reads at, which also determines
	 * whether it is an {@linkplain #isAllChangesetsSession all-changesets}
	 * session.
	 */
	public void setTemporalIdentifier(@Nullable Object temporalIdentifier) {
		this.temporalIdentifier = temporalIdentifier;
		allChangesetsSession = temporalIdentifier == AuditLog.ALL_CHANGESETS;
	}

	/**
	 * Perform the action reading at the given changeset, or at the
	 * current state when it is {@code null}, without changing whether
	 * this is an all-changesets session.
	 */
	public <T> T withTemporalIdentifier(@Nullable Object changesetId, @Nonnull Supplier<T> action) {
		final var previous = temporalIdentifier;
		temporalIdentifier = changesetId;
		try {
			return action.get();
		}
		finally {
			temporalIdentifier = previous;
		}
	}

	/**
	 * Perform the action reading at the given changeset, or at the
	 * current state when it is {@code null}, without changing whether
	 * this is an all-changesets session.
	 */
	public void withTemporalIdentifier(@Nullable Object changesetId, @Nonnull Runnable action) {
		withTemporalIdentifier( changesetId, () -> {
			action.run();
			return null;
		} );
	}

	/**
	 * Perform the action reading at the changeset captured by a proxy, a
	 * collection, or an entity key when it was created. In an all-changesets
	 * session, {@code null} means current state; otherwise, it means the
	 * changeset the session reads at.
	 */
	public <T> T withCapturedTemporalIdentifier(@Nullable Object changesetId, @Nonnull Supplier<T> action) {
		return changesetId != null || allChangesetsSession
				? withTemporalIdentifier( changesetId, action )
				: action.get();
	}

	/**
	 * Perform the action reading at the changeset captured by a proxy, a
	 * collection, or an entity key when it was created.
	 *
	 * @see #withCapturedTemporalIdentifier(Object, Supplier)
	 */
	public void withCapturedTemporalIdentifier(@Nullable Object changesetId, @Nonnull Runnable action) {
		withCapturedTemporalIdentifier( changesetId, () -> {
			action.run();
			return null;
		} );
	}

	/**
	 * Perform the action reading at the given changeset, and reading the
	 * history tables of temporal entities if {@code historyTables}.
	 */
	public <T> T withTemporalIdentifier(
			@Nullable Object changesetId,
			boolean historyTables,
			@Nonnull Supplier<T> action) {
		return withTemporalIdentifier( changesetId, () -> withHistoryTables( historyTables, action ) );
	}

	/**
	 * Perform the action reading the history tables of temporal entities
	 * in place of their current tables, if {@code historyTables}, so that
	 * their state can be restricted to a revision given by a column,
	 * without changing the changeset the session reads at.
	 */
	public <T> T withHistoryTables(boolean historyTables, @Nonnull Supplier<T> action) {
		final boolean previous = this.historyTables;
		this.historyTables = historyTables;
		try {
			return action.get();
		}
		finally {
			this.historyTables = previous;
		}
	}

	/**
	 * Whether the history tables of temporal entities are currently read
	 * in place of their current tables.
	 *
	 * @see #withHistoryTables
	 */
	public boolean readsHistoryTables() {
		return historyTables;
	}

	/**
	 * Whether the session currently reads every revision.
	 */
	public boolean isAllRevisions() {
		return temporalIdentifier == AuditLog.ALL_CHANGESETS;
	}

	/**
	 * Whether the session was opened at {@link AuditLog#ALL_CHANGESETS},
	 * even while it loads a snapshot at one changeset.
	 */
	public boolean isAllChangesetsSession() {
		return allChangesetsSession;
	}


	// internal fetch profile support ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~

	public <T> T fromInternalFetchProfile(@Nonnull CascadingFetchProfile profile, @Nonnull Supplier<T> supplier) {
		final var previous = enabledCascadingFetchProfile;
		final var previousSuspended = suspendedCascadingFetchProfile;
		enabledCascadingFetchProfile = profile;
		suspendedCascadingFetchProfile = null;
		try {
			return supplier.get();
		}
		finally {
			enabledCascadingFetchProfile = previous;
			suspendedCascadingFetchProfile = previousSuspended;
		}
	}

	/**
	 * Perform the action outside the given cascading fetch-profile, if it is
	 * the one in effect.
	 */
	public <T> T withoutInternalFetchProfile(@Nonnull CascadingFetchProfile profile, @Nonnull Supplier<T> supplier) {
		if ( enabledCascadingFetchProfile != profile ) {
			return supplier.get();
		}
		enabledCascadingFetchProfile = null;
		suspendedCascadingFetchProfile = profile;
		try {
			return supplier.get();
		}
		finally {
			enabledCascadingFetchProfile = profile;
			suspendedCascadingFetchProfile = null;
		}
	}

	/**
	 * Whether the action in progress is being performed
	 * {@linkplain #withoutInternalFetchProfile outside} the given cascading
	 * fetch-profile. Work which is deferred until after the action would be
	 * done with the fetch-profile in effect again.
	 */
	public boolean isInternalFetchProfileSuspended(@Nonnull CascadingFetchProfile profile) {
		return suspendedCascadingFetchProfile == profile;
	}

	/**
	 * Fetch-profile to apply, if one, when building the result-graph
	 * for cascade fetching - for example, the result-graph used when
	 * handling a {@linkplain org.hibernate.Session#merge merge} to
	 * immediately load additional based on {@linkplain jakarta.persistence.CascadeType#MERGE}
	 */
	@Nullable
	public CascadingFetchProfile getEnabledCascadingFetchProfile() {
		return enabledCascadingFetchProfile;
	}

	public boolean hasEnabledCascadingFetchProfile() {
		return enabledCascadingFetchProfile != null;
	}

	/**
	 * Set the effective {@linkplain #getEnabledCascadingFetchProfile() cascading fetch-profile}
	 */
	public void setEnabledCascadingFetchProfile(@Nullable CascadingFetchProfile enabledCascadingFetchProfile) {
		this.enabledCascadingFetchProfile = enabledCascadingFetchProfile;
	}


	// filter support ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~

	public boolean hasEnabledFilters() {
		return enabledFilters != null && !enabledFilters.isEmpty();
	}

	@Nonnull
	public Map<String,Filter> getEnabledFilters() {
		final var enabledFilters = this.enabledFilters;
		if ( enabledFilters == null ) {
			return emptyMap();
		}
		else {
			// First, validate all the enabled filters...
			for ( var filter : enabledFilters.values() ) {
				//TODO: this implementation has bad performance
				filter.validate();
			}
			return enabledFilters;
		}
	}

	/**
	 * Returns an unmodifiable Set of enabled filter names.
	 * @return an unmodifiable Set of enabled filter names.
	 */
	@Nonnull
	public Set<String> getEnabledFilterNames() {
		return enabledFilters == null ? emptySet() : unmodifiableSet( enabledFilters.keySet() );
	}

	@Nullable
	public Filter getEnabledFilter(@Nonnull String filterName) {
		return enabledFilters == null ? null : enabledFilters.get( filterName );
	}

	@Nonnull
	public Filter enableFilter(@Nonnull SessionCreationOption.EnabledFilter enabledFilterOption) {
		final var filter = enableFilter( enabledFilterOption.name() );
		for ( var entry : enabledFilterOption.arguments().entrySet() ) {
			setFilterParameter( filter, entry.getKey(), entry.getValue() );
		}
		return filter;
	}

	private static void setFilterParameter(
			@Nonnull Filter filter,
			@Nonnull String parameterName,
			Object argument) {
		if ( argument instanceof Collection<?> argumentList ) {
			filter.setParameterList( parameterName, argumentList );
		}
		else if ( argument instanceof Object[] argumentArray ) {
			filter.setParameterList( parameterName, argumentArray );
		}
		else {
			filter.setParameter( parameterName, argument );
		}
	}

	@Nonnull
	public Filter enableFilter(@Nonnull String filterName) {
		final var filter = new FilterImpl( sessionFactory.getFilterDefinition( filterName ) );
		if ( enabledFilters == null ) {
			enabledFilters = new TreeMap<>();
		}
		enabledFilters.put( filterName, filter );
		return filter;
	}

	public void disableFilter(@Nonnull String filterName) {
		if ( enabledFilters != null ) {
			enabledFilters.remove( filterName );
		}
	}

//	public Object getFilterParameterValue(String filterParameterName) {
//		final String[] parsed = parseFilterParameterName( filterParameterName );
//		if ( enabledFilters == null ) {
//			throw new IllegalArgumentException( "Filter [" + parsed[0] + "] currently not enabled" );
//		}
//		final var filter = (FilterImpl) enabledFilters.get( parsed[0] );
//		if ( filter == null ) {
//			throw new IllegalArgumentException( "Filter [" + parsed[0] + "] currently not enabled" );
//		}
//		return filter.getParameter( parsed[1] );
//	}
//
//	public static String[] parseFilterParameterName(String filterParameterName) {
//		final int dot = filterParameterName.lastIndexOf( '.' );
//		if ( dot <= 0 ) {
//			throw new IllegalArgumentException(
//					"Invalid filter-parameter name format [" + filterParameterName + "]; expecting {filter-name}.{param-name}"
//			);
//		}
//		final String filterName = filterParameterName.substring( 0, dot );
//		final String parameterName = filterParameterName.substring( dot + 1 );
//		return new String[] { filterName, parameterName };
//	}


	// fetch profile support ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~

	public boolean hasEnabledFetchProfiles() {
		return enabledFetchProfileNames != null && !enabledFetchProfileNames.isEmpty();
	}

	@Nonnull
	public Set<String> getEnabledFetchProfileNames() {
		return enabledFetchProfileNames == null ? emptySet() : enabledFetchProfileNames;
	}

	private void checkFetchProfileName(@Nonnull String name) {
		if ( !sessionFactory.containsFetchProfileDefinition( name ) ) {
			throw new UnknownProfileException( name );
		}
	}

	public boolean isFetchProfileEnabled(@Nonnull String name) throws UnknownProfileException {
		checkFetchProfileName( name );
		return enabledFetchProfileNames != null && enabledFetchProfileNames.contains( name );
	}

	public void enableFetchProfile(@Nonnull String name) throws UnknownProfileException {
		checkFetchProfileName( name );
		if ( enabledFetchProfileNames == null ) {
			enabledFetchProfileNames = new HashSet<>();
		}
		enabledFetchProfileNames.add( name );
	}

	public void disableFetchProfile(@Nonnull String name) throws UnknownProfileException {
		checkFetchProfileName( name );
		if ( enabledFetchProfileNames != null ) {
			enabledFetchProfileNames.remove( name );
		}
	}

	@Internal
	@Nullable
	public HashSet<String> adjustFetchProfiles(
			@Nullable Set<String> disabledFetchProfiles,
			@Nullable Set<String> enabledFetchProfiles) {
		final var oldFetchProfiles =
				enabledFetchProfileNames != null && !enabledFetchProfileNames.isEmpty()
						? new HashSet<>( enabledFetchProfileNames )
						: null;
		if ( disabledFetchProfiles != null && enabledFetchProfileNames != null ) {
			enabledFetchProfileNames.removeAll( disabledFetchProfiles );
		}
		if ( enabledFetchProfiles != null ) {
			if ( enabledFetchProfileNames == null ) {
				enabledFetchProfileNames = new HashSet<>();
			}
			enabledFetchProfileNames.addAll( enabledFetchProfiles );
		}
		return oldFetchProfiles;
	}

	@Internal
	public void setEnabledFetchProfileNames(@Nullable HashSet<String> enabledFetchProfileNames) {
		this.enabledFetchProfileNames = enabledFetchProfileNames;
	}

	@Nonnull
	public EffectiveEntityGraph getEffectiveEntityGraph() {
		return effectiveEntityGraph;
	}

	@Nullable
	public Boolean getReadOnly() {
		return readOnly;
	}

	public void setReadOnly(@Nullable Boolean readOnly) {
		this.readOnly = readOnly;
	}

	public int getBatchSize() {
		return batchSize;
	}

	public void setBatchSize(int batchSize) {
		this.batchSize = batchSize;
	}

	public boolean hasBatchSizeOverride() {
		return fetchOptions.hasBatchSize();
	}

	public <T> T withFetchOptions(
			@Nonnull SharedSessionContractImplementor session,
			@Nonnull FetchOptions options,
			@Nonnull Supplier<T> supplier) {
		if ( !options.hasOptions() && !fetchOptions.hasOptions() ) {
			return supplier.get();
		}
		else {
			final var previousOptions = fetchOptions;
			fetchOptions = options;
			try {
				if ( fetchOptions.hasCacheModes() ) {
					final var previousCacheMode = session.getCacheMode();
					final var effectiveCacheMode = fetchOptions.overrideCacheMode( previousCacheMode );
					final boolean overrideCacheMode = effectiveCacheMode != previousCacheMode;
					if ( overrideCacheMode ) {
						session.setCacheMode( effectiveCacheMode );
					}
					try {
						return supplier.get();
					}
					finally {
						if ( overrideCacheMode ) {
							session.setCacheMode( previousCacheMode );
						}
					}
				}
				else {
					return supplier.get();
				}
			}
			finally {
				this.fetchOptions = previousOptions;
			}
		}
	}

	public int effectiveBatchSize(CollectionPersister persister) {
		final var batchSizeOverride = fetchOptions.batchSize();
		if ( batchSizeOverride != null ) {
			return batchSizeOverride;
		}
		else {
			final int persisterBatchSize = persister.getBatchSize();
			// persister-specific batch size overrides global setting
			// (note that due to legacy, -1 means no explicit setting)
			return persisterBatchSize >= 0 ? persisterBatchSize : batchSize;
		}
	}

	public boolean effectivelyBatchLoadable(CollectionPersister persister) {
		final var batchSizeOverride = fetchOptions.batchSize();
		return batchSizeOverride == null
				? persister.isBatchLoadable() || effectiveBatchSize( persister ) > 1
				: batchSizeOverride > 1;
	}

	public int effectiveBatchSize(EntityPersister persister) {
		final var batchSizeOverride = fetchOptions.batchSize();
		if ( batchSizeOverride != null ) {
			return batchSizeOverride;
		}
		else {
			final int persisterBatchSize = persister.getBatchSize();
			// persister-specific batch size overrides global setting
			// (note that due to legacy, -1 means no explicit setting)
			return persisterBatchSize >= 0 ? persisterBatchSize : batchSize;
		}
	}

	public boolean effectivelyBatchLoadable(@Nonnull EntityPersister persister) {
		final var batchSizeOverride = fetchOptions.batchSize();
		return batchSizeOverride == null
				? persister.isBatchLoadable() || effectiveBatchSize( persister ) > 1
				: batchSizeOverride > 1;
	}

	public boolean getSubselectFetchEnabled() {
		return subselectFetchEnabled;
	}

	public void setSubselectFetchEnabled(boolean subselectFetchEnabled) {
		this.subselectFetchEnabled = subselectFetchEnabled;
	}

	public boolean effectiveSubselectFetchEnabled(@Nonnull CollectionPersister persister) {
		return subselectFetchEnabled
			|| fetchOptions.fetchMethod() == FetchMethod.BY_SUBQUERY
			|| persister.isSubselectLoadable()
			|| isSubselectFetchEnabledInProfile( persister );
	}

	private boolean isSubselectFetchEnabledInProfile(@Nonnull CollectionPersister persister) {
		if ( hasEnabledFetchProfiles() ) {
			final var sqlTranslationEngine = persister.getFactory().getSqlTranslationEngine();
			for ( String profile : getEnabledFetchProfileNames() ) {
				final var fetchProfile = sqlTranslationEngine.getFetchProfile( profile )	;
				if ( fetchProfile != null ) {
					final var fetch = fetchProfile.getFetchByRole( persister.getRole() );
					if ( fetch != null && fetch.getMethod() == SUBSELECT) {
						return true;
					}
				}
			}
		}
		return false;
	}

	public boolean hasSubselectLoadableAttributes(@Nonnull EntityPersister persister) {
		return canUseAttributeFetchOptions( effectiveEntityGraph ) && persister.hasSubselectLoadableAttributes()
			|| subselectFetchEnabled && persister.hasCollections()
			|| hasSubselectLoadableCollectionsEnabledInProfile( persister )
			|| hasSubselectLoadableCollectionsEnabledInGraph( effectiveEntityGraph, persister );
	}

	public boolean hasSubselectLoadableAttributes(
			@Nonnull EntityPersister persister,
			@Nullable AppliedGraph appliedGraph) {
		return canUseAttributeFetchOptions( appliedGraph ) && hasSubselectLoadableAttributes( persister )
			|| hasSubselectLoadableCollectionsEnabledInGraph( appliedGraph, persister );
	}

	private static boolean canUseAttributeFetchOptions(@Nullable AppliedGraph appliedGraph) {
		return appliedGraph == null || appliedGraph.getSemantic() != GraphSemantic.FETCH;
	}

	private boolean hasSubselectLoadableCollectionsEnabledInProfile(@Nonnull EntityPersister persister) {
		if ( hasEnabledFetchProfiles() ) {
			final var sqlTranslationEngine = persister.getFactory().getSqlTranslationEngine();
			for ( String profile : getEnabledFetchProfileNames() ) {
				if ( sqlTranslationEngine.getFetchProfile( profile )
						.hasSubselectLoadableCollectionsEnabled( persister ) ) {
					return true;
				}
			}
		}
		return false;
	}

	private boolean hasSubselectLoadableCollectionsEnabledInGraph(
			@Nullable AppliedGraph appliedGraph,
			@Nonnull EntityPersister persister) {
		final var graph = appliedGraph == null ? null : appliedGraph.getGraph();
		if ( graph == null || appliedGraph.getSemantic() == null ) {
			return false;
		}

		final var jpaMetamodel = sessionFactory.getJpaMetamodel();
		var entityType = jpaMetamodel.findEntityType( persister.getEntityName() );
		if ( entityType == null ) {
			entityType = jpaMetamodel.findEntityType( persister.getMappedClass() );
		}
		return entityType != null
			&& hasSubselectLoadableCollectionsEnabledInGraph( graph, entityType );
	}

	private static boolean hasSubselectLoadableCollectionsEnabledInGraph(
			@Nonnull GraphImplementor<?> graph,
			@Nonnull EntityDomainType<?> entityType) {
		if ( appliesTo( graph, entityType )
				&& hasDirectBulkSelectNode( graph ) ) {
			return true;
		}

		for ( var subgraph : graph.getTreatedSubgraphs().values() ) {
			if ( hasSubselectLoadableCollectionsEnabledInGraph( subgraph, entityType ) ) {
				return true;
			}
		}
		for ( var node : graph.getNodes().values() ) {
			for ( var subgraph : node.getSubGraphs().values() ) {
				if ( hasSubselectLoadableCollectionsEnabledInGraph( subgraph, entityType ) ) {
					return true;
				}
			}
			for ( var subgraph : node.getKeySubGraphs().values() ) {
				if ( hasSubselectLoadableCollectionsEnabledInGraph( subgraph, entityType ) ) {
					return true;
				}
			}
		}
		return false;
	}

	private static boolean hasDirectBulkSelectNode(@Nonnull GraphImplementor<?> graph) {
		for ( var node : graph.getNodes().values() ) {
			if ( node.getFetchType() != FetchType.LAZY
					&& node.getOptions().contains( FetchMethod.BY_SUBQUERY ) ) {
				return true;
			}
		}
		return false;
	}

	public void withAppliedGraph(GraphSemantic semantic, RootGraphImplementor<?> graph, Runnable action) {
		effectiveEntityGraph.withAppliedGraph( semantic, graph, action );
	}

	public <T> T fromAppliedGraph(GraphSemantic semantic, RootGraphImplementor<?> graph, Supplier<T> action) {
		return effectiveEntityGraph.fromAppliedGraph( semantic, graph, action );
	}
}
