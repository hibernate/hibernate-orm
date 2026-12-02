package org.hibernate.sql.results.graph.collection.internal;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

import jakarta.annotation.Nullable;
import org.hibernate.dialect.function.json.MariaDBJsonArrayAggFunction;
import org.hibernate.dialect.function.json.MySQLJsonArrayAggFunction;
import org.hibernate.engine.FetchTiming;
import org.hibernate.engine.spi.FetchOptions;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.metamodel.mapping.JdbcMappingContainer;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.query.sqm.function.FunctionRenderer;
import org.hibernate.query.sqm.function.SelfRenderingFunctionSqlAstExpression;
import org.hibernate.query.sqm.function.SelfRenderingOrderedSetAggregateFunctionSqlAstExpression;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.SqlAstNode;
import org.hibernate.sql.ast.spi.creation.SqlAstCreationState;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.JsonNullBehavior;
import org.hibernate.sql.ast.spi.query.expression.SelfRenderingExpression;
import org.hibernate.sql.ast.spi.query.from.SqlAstJoinType;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.ast.spi.query.select.SortSpecification;
import org.hibernate.sql.ast.spi.query.select.SqlSelection;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.results.graph.AssemblerCreationState;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.DomainResultCreationState;
import org.hibernate.sql.results.graph.Fetch;
import org.hibernate.sql.results.graph.FetchList;
import org.hibernate.sql.results.graph.FetchParent;
import org.hibernate.sql.results.graph.Fetchable;
import org.hibernate.sql.results.graph.InitializerParent;
import org.hibernate.sql.results.graph.collection.CollectionInitializer;
import org.hibernate.sql.results.internal.SqlSelectionImpl;
import org.hibernate.sql.results.jdbc.internal.JsonArrayResultSet;
import org.hibernate.sql.spi.SqlAppender;
import org.hibernate.type.BasicType;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.java.JavaType;

/**
 * A collection fetch with {@link org.hibernate.FetchMethod#NESTED}: the
 * elements of the collection are aggregated into a single value of the row
 * of the owner, using a correlated subquery in the projection list:
 * <pre>
 * (select json_arrayagg(json_array(b.id, b.title, b.author_id)) from Book b where b.author_id = a.id)
 * </pre>
 * The fetches of the elements are created {@linkplain DomainResultCreationState#withSubquery
 * in the scope of the subquery}, just as they would be for the query of a collection loader,
 * and so the select list of the subquery is exactly the list of values the element
 * initializers read. Each element is aggregated as a positional JSON array of these
 * values, which the {@link NestedCollectionInitializer} reads as the rows of a
 * {@link JsonArrayResultSet}.
 *
 * @author Khurelkhuyag
 *
 * @since 8.1
 */
public class NestedCollectionFetch extends CollectionFetch {
	private FetchList fetches;
	private List<SqlSelection> rowSelections;
	private SqlSelection aggregateSelection;
	private boolean counted;
	private @Nullable DomainResult<?> collectionKeyResult;

	/**
	 * Creates a nested fetch for the given collection, or returns {@code null}
	 * if the collection or the dialect does not support it, in which case the
	 * collection should be fetched using a secondary select.
	 */
	public static @Nullable NestedCollectionFetch create(
			NavigablePath fetchedPath,
			PluralAttributeMapping fetchedAttribute,
			FetchParent fetchParent,
			FetchOptions fetchOptions,
			DomainResultCreationState creationState) {
		final var creationContext = creationState.getSqlAstCreationState().getCreationContext();
		if ( !creationContext.getDialect().supportsNestedCollectionFetch()
				// a collection of the element of a nested collection is fetched by a secondary select
				|| creationState.isInSubquery()
				|| !isSupported( fetchedAttribute ) ) {
			return null;
		}
		final var functionRegistry = creationContext.getSqmFunctionRegistry();
		if ( functionRegistry.findFunctionDescriptor( "json_array" ) instanceof FunctionRenderer jsonArray
				&& functionRegistry.findFunctionDescriptor( "json_arrayagg" ) instanceof FunctionRenderer jsonArrayAgg ) {
			final var fetch = new NestedCollectionFetch( fetchedPath, fetchedAttribute, fetchParent, fetchOptions );
			return fetch.resolve( jsonArray, jsonArrayAgg, creationState ) ? fetch : null;
		}
		else {
			return null;
		}
	}

	private static boolean isSupported(PluralAttributeMapping attribute) {
		return switch ( attribute.getMappedType().getCollectionSemantics().getCollectionClassification() ) {
			case BAG, SET, ORDERED_SET, SORTED_SET, LIST -> true;
			default -> false;
		};
	}

	private NestedCollectionFetch(
			NavigablePath fetchedPath,
			PluralAttributeMapping fetchedAttribute,
			FetchParent fetchParent,
			FetchOptions fetchOptions) {
		super( fetchedPath, fetchedAttribute, fetchParent, fetchOptions );
	}

	/**
	 * Creates the fetches of the elements in the scope of the subquery, and, if
	 * every value they read can be decoded from JSON, the aggregate in the outer
	 * query.
	 */
	private boolean resolve(
			FunctionRenderer jsonArray,
			FunctionRenderer jsonArrayAgg,
			DomainResultCreationState creationState) {
		final var fetchedPath = getNavigablePath();
		final var fetchedAttribute = getFetchedMapping();
		final var sqlAstCreationState = creationState.getSqlAstCreationState();
		final var typeConfiguration = sqlAstCreationState.getCreationContext().getTypeConfiguration();
		final var ownerTableGroup =
				sqlAstCreationState.getFromClauseAccess().getTableGroup( getFetchParent().getNavigablePath() );

		// The collection table group is not joined to the owner, it is
		// the root of the subquery, and the join predicate its restriction
		final var tableGroupJoin = fetchedAttribute.createTableGroupJoin(
				fetchedPath,
				ownerTableGroup,
				null,
				null,
				SqlAstJoinType.INNER,
				false,
				false,
				sqlAstCreationState
		);
		final var collectionTableGroup = tableGroupJoin.getJoinedGroup();
		final var subquery = new QuerySpec( false, 1 );
		subquery.getFromClause().addRoot( collectionTableGroup );
		subquery.applyPredicate( tableGroupJoin.getPredicate() );

		final var orderBy = creationState.withSubquery( subquery, () -> {
			sqlAstCreationState.getFromClauseAccess().registerTableGroup( fetchedPath, collectionTableGroup );
			fetches = creationState.visitFetches( this );
			return orderBy( fetchedAttribute, collectionTableGroup, sqlAstCreationState );
		} );

		rowSelections = subquery.getSelectClause().getSqlSelections();
		if ( !isSupported( rowSelections ) ) {
			return false;
		}

		// a virtual selection reads a value already in the row
		final List<SqlAstNode> row = new ArrayList<>( rowSelections.size() + 1 );
		for ( var selection : rowSelections ) {
			if ( !selection.isVirtual() ) {
				row.add( selection.getExpression() );
			}
		}
		row.add( JsonNullBehavior.NULL );

		final BasicType<String> jsonType =
				typeConfiguration.getBasicTypeRegistry().resolve( String.class, SqlTypes.JSON );
		final var aggregate = new SelfRenderingOrderedSetAggregateFunctionSqlAstExpression<>(
				"json_arrayagg",
				jsonArrayAgg,
				List.of( new SelfRenderingFunctionSqlAstExpression<>( "json_array", jsonArray, row, jsonType, jsonType ) ),
				null,
				orderBy,
				jsonType,
				// read the aggregated value as text
				typeConfiguration.getBasicTypeForJavaType( String.class )
		);

		// group_concat silently truncates its result to group_concat_max_len,
		// the number of rows is aggregated too, so that a truncation is detected
		counted = jsonArrayAgg instanceof MySQLJsonArrayAggFunction
				|| jsonArrayAgg instanceof MariaDBJsonArrayAggFunction;
		final var aggregateQuery = new QuerySpec( false, 1 );
		for ( var root : subquery.getFromClause().getRoots() ) {
			aggregateQuery.getFromClause().addRoot( root );
		}
		aggregateQuery.applyPredicate( subquery.getWhereClauseRestrictions() );
		aggregateQuery.getSelectClause()
				.addSqlSelection( new SqlSelectionImpl( 0, counted ? new Counted( aggregate ) : aggregate ) );

		final var keyDescriptor = fetchedAttribute.getKeyDescriptor();
		collectionKeyResult = keyDescriptor.getTargetPart().isEntityIdentifierMapping()
				? null
				: keyDescriptor.createTargetDomainResult( fetchedPath, ownerTableGroup, getFetchParent(), creationState );
		aggregateSelection = sqlAstCreationState.getSqlExpressionResolver().resolveSqlSelection(
				new SelectStatement( aggregateQuery ),
				typeConfiguration.getJavaTypeRegistry().resolveDescriptor( String.class ),
				getFetchParent(),
				typeConfiguration
		);
		return true;
	}

	/**
	 * Can the database render every value of the row in a JSON document? How a
	 * value is read from the row is left to its {@link SqlSelection#getJdbcValueExtractor()
	 * extractor}, as usual.
	 */
	private static boolean isSupported(List<SqlSelection> selections) {
		for ( var selection : selections ) {
			final var expressionType = selection.getExpressionType();
			if ( expressionType == null
					|| expressionType.getJdbcTypeCount() != 1
					|| !JsonArrayResultSet.supportsSqlType(
							expressionType.getSingleJdbcMapping().getJdbcType().getDefaultSqlTypeCode() ) ) {
				return false;
			}
		}
		return true;
	}

	/**
	 * Renders {@code concat('[',count(*),',',aggregate,']')}, that is, {@code [2,[[1,"a"],[2,"b"]]]},
	 * which is null for an empty collection.
	 */
	private record Counted(Expression aggregate) implements SelfRenderingExpression {
		@Override
		public void renderToSql(SqlAppender sqlAppender, SqlAstTranslator<?> walker, SessionFactoryImplementor sf) {
			sqlAppender.appendSql( "concat('[',count(*),','," );
			aggregate.accept( walker );
			sqlAppender.appendSql( ",']')" );
		}

		@Override
		public JdbcMappingContainer getExpressionType() {
			return aggregate.getExpressionType();
		}
	}

	private static List<SortSpecification> orderBy(
			PluralAttributeMapping attribute,
			TableGroup collectionTableGroup,
			SqlAstCreationState creationState) {
		final var orderByFragment = attribute.getOrderByFragment();
		final var manyToManyOrderByFragment = attribute.getManyToManyOrderByFragment();
		if ( orderByFragment == null && manyToManyOrderByFragment == null ) {
			// a list is ordered by its index column when it is read
			return List.of();
		}
		else {
			final var querySpec = new QuerySpec( false );
			if ( orderByFragment != null ) {
				orderByFragment.apply( querySpec, collectionTableGroup, creationState );
			}
			if ( manyToManyOrderByFragment != null ) {
				manyToManyOrderByFragment.apply( querySpec, collectionTableGroup, creationState );
			}
			return querySpec.getSortSpecifications();
		}
	}

	@Override
	public FetchTiming getTiming() {
		// the collection is not joined, so it does not affect the rows of the result set,
		// just like a SelectEagerCollectionFetch
		return FetchTiming.DELAYED;
	}

	@Override
	public boolean hasTableGroup() {
		return false;
	}

	@Override
	public FetchList getFetches() {
		return fetches;
	}

	@Override
	public @Nullable Fetch findFetch(Fetchable fetchable) {
		return fetches.get( fetchable );
	}

	@Override
	public CollectionInitializer<?> createInitializer(InitializerParent<?> parent, AssemblerCreationState creationState) {
		final var attribute = getFetchedMapping();
		final var indexDescriptor = attribute.getIndexDescriptor();
		return new NestedCollectionInitializer(
				getNavigablePath(),
				attribute,
				parent,
				collectionKeyResult,
				aggregateSelection,
				counted,
				rowSelections,
				fetches.get( attribute.getElementDescriptor() ),
				indexDescriptor == null ? null : fetches.get( indexDescriptor ),
				getFetchOptions(),
				creationState
		);
	}

	@Override
	public JavaType<?> getResultJavaType() {
		return getFetchedMapping().getJavaType();
	}

	@Override
	public void collectValueIndexesToCache(BitSet valueIndexes) {
		if ( collectionKeyResult != null ) {
			collectionKeyResult.collectValueIndexesToCache( valueIndexes );
		}
		valueIndexes.set( aggregateSelection.getValuesArrayPosition() );
	}
}
