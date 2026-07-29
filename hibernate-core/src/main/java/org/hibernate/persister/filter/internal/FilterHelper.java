package org.hibernate.persister.filter.internal;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.regex.Pattern;

import org.hibernate.Filter;
import org.hibernate.MappingException;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.FilterDefinition;
import org.hibernate.mapping.FilterConfiguration;
import org.hibernate.metamodel.mapping.JdbcMapping;

import org.hibernate.boot.model.relational.SqlStringGenerationContext;
import org.hibernate.dialect.Dialect;
import org.hibernate.engine.spi.LoadQueryInfluencers;
import org.hibernate.metamodel.mapping.Restrictable;
import org.hibernate.metamodel.spi.MappingMetamodelImplementor;
import org.hibernate.metamodel.spi.RuntimeModelCreationContext;
import org.hibernate.persister.entity.EntityNameUse;
import org.hibernate.persister.filter.FilterAliasGenerator;
import org.hibernate.sql.Template;
import org.hibernate.sql.ast.spi.creation.SqlAstCreationState;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.predicate.FilterPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.type.spi.TypeConfiguration;

import static java.util.regex.Matcher.quoteReplacement;
import static org.hibernate.internal.FilterImpl.MARKER;
import static org.hibernate.internal.util.NullnessUtil.castNonNull;
import static org.hibernate.internal.util.StringHelper.JAVA_IDENTIFIER_PATTERN;
import static org.hibernate.internal.util.StringHelper.isNotEmpty;
import static org.hibernate.internal.util.StringHelper.replace;
import static org.hibernate.internal.util.StringHelper.safeInterning;
import static org.hibernate.internal.util.collections.CollectionHelper.isNotEmpty;

/**
 * Utility methods for dealing with {@linkplain FilterConfiguration filters}.
 *
 * @author Steve Ebersole
 * @author Rob Worsnop
 * @author Nathan Xu
 */
public class FilterHelper {
	// Only capture colons outside quoted text, comments and :: casts.
	private static final Pattern FILTER_TOKEN =
			Pattern.compile( "'[^']*'|\"[^\"]*\"|--[^\r\n]*|/\\*.*?\\*/|::|(:)", Pattern.DOTALL );

	private final String[] filterNames;
	private final String[] filterConditions;
	private final boolean[] filterAutoAliasFlags;
	private final Map<String, String>[] filterAliasTableMaps;
	private final List<String>[] parameterNames;
	@Nullable
	private final Map<String, String> tableToEntityName;

	public FilterHelper(@Nonnull List<FilterConfiguration> filters, @Nonnull SessionFactoryImplementor factory) {
		this( filters, null, factory );
	}

	public FilterHelper(List<FilterConfiguration> filters, RuntimeModelCreationContext creationContext) {
		this( filters, null, creationContext );
	}

	/**
	 * The map of defined filters.  This is expected to be in format
	 * where the filter names are the map keys, and the defined
	 * conditions are the values.
	 *
	 * @param filters The map of defined filters.
	 * @param factory The session factory
	 */
	public FilterHelper(List<FilterConfiguration> filters, Map<String, String> tableToEntityName, SessionFactoryImplementor factory) {
		this(
				filters,
				tableToEntityName,
				factory.getMappingMetamodel(),
				factory.getSqlStringGenerationContext(),
				factory.getJdbcServices().getDialect(),
				factory.getTypeConfiguration(),
				factory::getFilterDefinition
		);
	}

	public FilterHelper(
			List<FilterConfiguration> filters,
			Map<String, String> tableToEntityName,
			RuntimeModelCreationContext creationContext) {
		this(
				filters,
				tableToEntityName,
				creationContext.getDomainModel(),
				creationContext.getSqlStringGenerationContext(),
				creationContext.getDialect(),
				creationContext.getTypeConfiguration(),
				creationContext.getBootModel().getFilterDefinitions()::get
		);
	}

	private FilterHelper(
			List<FilterConfiguration> filters,
			Map<String, String> tableToEntityName,
			MappingMetamodelImplementor mappingMetamodel,
			SqlStringGenerationContext sqlStringGenerationContext,
			Dialect dialect,
			TypeConfiguration typeConfiguration,
			Function<String, FilterDefinition> filterDefinitions
	) {
		final int filterCount = filters.size();

		filterNames = new String[filterCount];
		filterConditions = new String[filterCount];
		filterAutoAliasFlags = new boolean[filterCount];
		filterAliasTableMaps = new Map[filterCount];
		parameterNames = new List[filterCount];
		this.tableToEntityName = tableToEntityName;

		for ( int i = 0; i < filters.size(); i++ ) {
			final var filter = filters.get( i );
			final String filterName = safeInterning( filter.getName() );
			filterNames[i] = filterName;
			filterConditions[i] = safeInterning( filter.getCondition() );

			filterAliasTableMaps[i] =
					filter.getAliasTableMap( mappingMetamodel, sqlStringGenerationContext );
			filterAutoAliasFlags[i] = false;

			injectAliases( dialect, typeConfiguration, filter, i );
			qualifyParameterNames( i, filterDefinitions.apply( filterName ).getParameterNames() );
		}
	}

	private void injectAliases(
			Dialect dialect,
			TypeConfiguration typeConfiguration,
			FilterConfiguration filter,
			int filterCount) {
		if ( ( filterAliasTableMaps[filterCount].isEmpty()
				|| isTableFromPersistentClass( filterAliasTableMaps[filterCount] ) )
				&& filter.useAutoAliasInjection() ) {
			final String autoAliasedCondition = Template.renderWhereStringTemplate(
					filter.getCondition(),
					MARKER,
					dialect,
					typeConfiguration
			);
			filterConditions[filterCount] = safeInterning( autoAliasedCondition );
			filterAutoAliasFlags[filterCount] = true;
		}
	}

	/**
	 * Look for parameters in the given condition. For each parameter, we:
	 * <ol>
	 *     <li>keep track of the name for later</li>
	 *     <li>replace {@code :{param-name}} with {@code :{filter-name}.{param-name}}
	 *     in the condition</li>
	 * </ol>
	 */
	private void qualifyParameterNames(int index, @Nonnull Set<String> declaredNames) {
		final var condition = filterConditions[index];
		final var matcher = FILTER_TOKEN.matcher( condition );
		final var identifier = JAVA_IDENTIFIER_PATTERN.matcher( condition );
		final var names = new ArrayList<String>();
		final var qualified = new StringBuilder();
		final var prefix = quoteReplacement( ":" + filterNames[index] + "." );
		while ( matcher.find() ) {
			if ( matcher.start( 1 ) >= 0 && identifier.region( matcher.end(), condition.length() ).lookingAt() ) {
				final var name = identifier.group();
				if ( !declaredNames.contains( name ) ) {
					throw new MappingException( "Condition of filter '" + filterNames[index]
							+ "' refers to undeclared parameter '" + name + "'" );
				}
				names.add( name );
				matcher.appendReplacement( qualified, prefix );
			}
		}
		if ( !names.isEmpty() ) {
			filterConditions[index] = safeInterning( matcher.appendTail( qualified ).toString() );
		}
		parameterNames[index] = names;
	}

	public static int indexOfFilterParameter(String sql, String marker, int start) {
		final var matcher = FILTER_TOKEN.matcher( sql ).region( start, sql.length() );
		while ( matcher.find() ) {
			if ( matcher.start( 1 ) >= 0 && sql.startsWith( marker, matcher.start() ) ) {
				return matcher.start();
			}
		}
		return -1;
	}

	private static boolean isTableFromPersistentClass(@Nonnull Map<String, String> aliasTableMap) {
		return aliasTableMap.size() == 1 && aliasTableMap.containsKey( null );
	}

	@Nonnull
	public String[] getFilterNames() {
		return filterNames;
	}

	/**
	 * The number of JDBC parameters in an expanded filter parameter list,
	 * or {@code -1} for a scalar (including a collection mapped as a basic value).
	 */
	public static int getParameterListSize(@Nullable Object value, @Nonnull JdbcMapping jdbcMapping) {
		if ( value instanceof Iterable<?> values
				&& !jdbcMapping.getJavaTypeDescriptor().isInstance( value ) ) {
			if ( values instanceof Collection<?> collection ) {
				return collection.size();
			}
			int size = 0;
			for ( var ignored : values ) {
				size++;
			}
			return size;
		}
		return -1;
	}

	public boolean isAffectedBy(@Nonnull Map<String, Filter> enabledFilters) {
		return isAffectedBy( enabledFilters, false );
	}

	public boolean isAffectedBy(@Nonnull Map<String, Filter> enabledFilters, boolean onlyApplyForLoadByKey) {
		for ( String filterName : filterNames ) {
			final var filter = enabledFilters.get( filterName );
			if ( filter != null
					&& ( !onlyApplyForLoadByKey || filter.isAppliedToLoadByKey() ) ) {
				return true;
			}
		}
		return false;
	}

	public void applyEnabledFilters(
			@Nonnull Consumer<Predicate> predicateConsumer,
			@Nullable FilterAliasGenerator aliasGenerator,
			@Nonnull Map<String, Filter> enabledFilters,
			boolean onlyApplyLoadByKeyFilters,
			@Nullable TableGroup tableGroup,
			@Nullable SqlAstCreationState creationState) {
		final var predicate = generateFilterPredicate(
				aliasGenerator,
				enabledFilters,
				onlyApplyLoadByKeyFilters,
				tableGroup,
				creationState
		);
		if ( predicate != null ) {
			predicateConsumer.accept( predicate );
		}
	}

	@Nullable
	private FilterPredicate generateFilterPredicate(
			@Nullable FilterAliasGenerator aliasGenerator,
			@Nonnull Map<String, Filter> enabledFilters,
			boolean onlyApplyLoadByKeyFilters,
			@Nullable TableGroup tableGroup,
			@Nullable SqlAstCreationState creationState) {
		final var filterPredicate = new FilterPredicate();

		for ( int i = 0, max = filterNames.length; i < max; i++ ) {
			final var enabledFilter = enabledFilters.get( filterNames[i] );
			if ( enabledFilter != null && ( !onlyApplyLoadByKeyFilters || enabledFilter.isAppliedToLoadByKey() ) ) {
				filterPredicate.applyFragment( render( aliasGenerator, i, tableGroup, creationState ),
						enabledFilter, parameterNames[i] );
			}
		}

		return filterPredicate.isEmpty() ? null : filterPredicate;

	}

	@Nonnull
	public String render(@Nullable FilterAliasGenerator aliasGenerator, @Nonnull Map<String, Filter> enabledFilters) {
		final var buffer = new StringBuilder();
		render( buffer, aliasGenerator, enabledFilters );
		return buffer.toString();
	}

	public void render(@Nonnull StringBuilder buffer, @Nullable FilterAliasGenerator aliasGenerator, @Nonnull Map<String, Filter> enabledFilters) {
		if ( isNotEmpty( filterNames ) ) {
			for ( int i = 0, max = filterNames.length; i < max; i++ ) {
				if ( enabledFilters.containsKey( filterNames[i] )
						&& isNotEmpty( filterConditions[i] ) ) {
					if ( !buffer.isEmpty() ) {
						buffer.append( " and " );
					}
					buffer.append( render( aliasGenerator, i, null, null ) );
				}
			}
		}
	}

	@Nonnull
	private String render(
			@Nullable FilterAliasGenerator aliasGenerator,
			int filterIndex,
			@Nullable TableGroup tableGroup,
			@Nullable SqlAstCreationState creationState) {
		final String condition = filterConditions[filterIndex];
		if ( aliasGenerator == null ) {
			return replace( condition, MARKER + ".", "");
		}
		else {
			final var aliasTableMap = filterAliasTableMaps[filterIndex];
			if ( filterAutoAliasFlags[filterIndex] ) {
				final String tableName = aliasTableMap.get( null );
				return replaceMarker( tableGroup, creationState, condition,
						aliasGenerator.getAlias( tableName ),
						tableName( tableGroup, tableName ) );
			}
			else if ( isTableFromPersistentClass( aliasTableMap ) ) {
				final String tableName = aliasTableMap.get( null );
				return replaceAlias( tableGroup, creationState, condition,
						"{alias}",
						aliasGenerator.getAlias( tableName ),
						tableName( tableGroup, tableName ) );
			}
			else {
				String newCondition = condition;
				for ( var entry : aliasTableMap.entrySet() ) {
					final String tableName = entry.getValue();
					newCondition =
							replaceAlias( tableGroup, creationState, newCondition,
									"{" + entry.getKey() + "}",
									aliasGenerator.getAlias( tableName ),
									tableName );
				}
				return newCondition;
			}
		}
	}

	@Nonnull
	private String replaceMarker(
			@Nullable TableGroup tableGroup, @Nullable SqlAstCreationState creationState,
			@Nonnull String condition, @Nullable String alias, @Nullable String tableName) {
		final String newCondition = replace( condition, MARKER, alias );
		if ( creationState != null
				&& tableToEntityName != null
				&& !newCondition.equals(condition) ) {
			registerEntityNameUsage( castNonNull( tableGroup ), creationState, tableName );
		}
		return newCondition;
	}

	@Nonnull
	private String replaceAlias(
			@Nullable TableGroup tableGroup, @Nullable SqlAstCreationState creationState,
			@Nonnull String condition, @Nonnull String placeholder, @Nullable String alias, @Nullable String tableName) {
		final String newCondition = replace( condition, placeholder, alias );
		if ( creationState != null
				&& tableToEntityName != null
				&& !newCondition.equals(condition) ) {
			registerEntityNameUsage( castNonNull( tableGroup ), creationState, tableName );
		}
		return newCondition;
	}

	private void registerEntityNameUsage(@Nonnull TableGroup tableGroup, @Nonnull SqlAstCreationState creationState, @Nullable String tableName) {
		String treatTargetTypeName = castNonNull( tableToEntityName ).get( tableName );
		if (treatTargetTypeName != null) {
			creationState.registerEntityNameUsage( tableGroup, EntityNameUse.EXPRESSION,
					treatTargetTypeName );
		}
	}

	@Nullable
	private static String tableName(@Nullable TableGroup tableGroup, @Nullable String tableName) {
		return tableName == null && tableGroup != null
				? tableGroup.getPrimaryTableReference().getTableId()
				: tableName;
	}
}
