package org.hibernate.query.sqm.mutation.internal;

import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;

import org.hibernate.LockMode;
import org.hibernate.LockOptions;
import org.hibernate.dialect.lock.spi.OuterJoinLockingType;
import org.hibernate.engine.jdbc.env.spi.JdbcEnvironment;
import org.hibernate.engine.jdbc.spi.JdbcServices;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.internal.util.MutableObject;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.MappingModelExpressible;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.transform.spi.ColumnValueTransformer;
import org.hibernate.metamodel.mapping.transform.spi.ColumnValueTransformer.Equality;
import org.hibernate.metamodel.model.domain.EntityDomainType;
import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.spi.QueryParameterImplementor;
import org.hibernate.query.sqm.spi.NodeBuilder;
import org.hibernate.query.sqm.spi.SqmQuerySource;
import org.hibernate.query.sqm.internal.CacheableSqmInterpretation;
import org.hibernate.query.sqm.internal.DomainParameterXref;
import org.hibernate.query.sqm.internal.SqmJdbcExecutionContextAdapter;
import org.hibernate.query.sqm.internal.SqmUtil;
import org.hibernate.query.sqm.spi.SqmParameterMappingModelResolutionAccess;
import org.hibernate.query.sqm.sql.spi.SqmTranslation;
import org.hibernate.query.sqm.sql.spi.SqmTranslator;
import org.hibernate.query.sqm.sql.spi.SqmTranslationRequest;
import org.hibernate.query.sqm.tree.spi.SqmDeleteOrUpdateStatement;
import org.hibernate.query.sqm.tree.spi.expression.SqmParameter;
import org.hibernate.query.sqm.tree.spi.from.SqmFromClause;
import org.hibernate.query.sqm.tree.spi.select.SqmQuerySpec;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectClause;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectStatement;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.from.SqlAstJoinType;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableReference;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;
import org.hibernate.sql.exec.spi.JdbcParametersList;
import org.hibernate.sql.exec.spi.JdbcSelect;
import org.hibernate.sql.results.internal.RowTransformerArrayImpl;
import org.hibernate.sql.results.internal.RowTransformerSingularReturnImpl;
import org.hibernate.sql.results.internal.SqlSelectionImpl;
import org.hibernate.sql.results.spi.ListResultsConsumer;
import org.hibernate.sql.results.spi.RowTransformer;
import org.jboss.logging.Logger;

import java.util.List;
import java.util.Map;

import jakarta.annotation.Nullable;

/**
 * Helper used to generate the SELECT for selection of an entity's identifier, here specifically intended to be used
 * as the SELECT portion of a multi-table SQM mutation
 *
 * @author Steve Ebersole
 */
public class MatchingIdSelectionHelper {
	private static final Logger LOG = Logger.getLogger( MatchingIdSelectionHelper.class );

	/// An ID table or CTE may carry a canonical key unchanged between tables.
	/// Keep the transformation on the original reference used by the HQL restriction.
	static ColumnReference matchingIdColumn(ColumnReference column) {
		return storedIdEquality( column.getValueTransformer() ) == null
				? column
				: column.withoutValueTransformer();
	}

	static @Nullable Equality storedIdEquality(@Nullable ColumnValueTransformer transformer) {
		final var equality = transformer == null ? null : transformer.getEqualityComparison();
		return equality != null && equality.canCompareDirectlyWith( equality ) ? equality : null;
	}

	public static ColumnReference matchingIdColumn(TableReference table, SelectableMapping column) {
		return matchingIdColumn( new ColumnReference( table, column ) );
	}

	/// Project the same keys for the ID CTE and for insertion into a temporary ID table.
	public static QuerySpec createMatchingIdSelection(
			EntityMappingType entity,
			TableGroup group,
			boolean queryRoot,
			@Nullable Predicate restriction
	) {
		final var query = new QuerySpec( queryRoot, 1 );
		query.getFromClause().addRoot( group );
		query.getSelectClause().makeDistinct( group.hasRealJoins() );
		entity.getIdentifierMapping().forEachSelectable( (index, selectable) -> {
			final var table = group.resolveTableReference(
					group.getNavigablePath(),
					selectable.getContainingTableExpression()
			);
			final var column = matchingIdColumn( table, selectable );
			query.getSelectClause().addSqlSelection( new SqlSelectionImpl( index, column ) );
		} );
		query.applyPredicate( restriction );
		return query;
	}

	/// Select the matching keys for a data-modifying CTE.
	public static SelectStatement generateMatchingIdSelectStatement(
			EntityMappingType targetEntityDescriptor,
			SqmDeleteOrUpdateStatement<?> sqmStatement,
			boolean queryRoot,
			Predicate restriction,
			MultiTableSqmMutationConverter sqmConverter,
			DomainQueryExecutionContext executionContext) {
		final EntityDomainType<?> entityDomainType = sqmStatement.getTarget().getModel();
		if ( LOG.isTraceEnabled() ) {
			LOG.tracef(
					"Starting generation of entity-id SQM selection - %s",
					entityDomainType.getHibernateEntityName()
			);
		}

		final var mutatingTableGroup = sqmConverter.getMutatingTableGroup();
		final var idSelectionQuery = createMatchingIdSelection(
				targetEntityDescriptor,
				mutatingTableGroup,
				queryRoot,
				restriction
		);

		targetEntityDescriptor.getEntityPersister().applyBaseRestrictions(
				idSelectionQuery::applyPredicate,
				mutatingTableGroup,
				true,
				executionContext.getSession().getLoadQueryInfluencers().getEnabledFilters(),
				false,
				null,
				sqmConverter
		);

		return new SelectStatement( idSelectionQuery );
	}

	/// Generates a query-spec for selecting all ids matching the restriction defined as part
	/// of the user's update/delete query.  This query-spec is generally used:
	///
	/// 	* to select all the matching ids via JDBC - see {@link MatchingIdSelectionHelper#selectMatchingIds}
	/// 	* as a sub-query restriction to insert rows into an "id table"
	public static SqmSelectStatement<?> generateMatchingIdSelectStatement(
			SqmDeleteOrUpdateStatement<?> sqmStatement,
			EntityMappingType entityDescriptor) {
		final NodeBuilder nodeBuilder = sqmStatement.nodeBuilder();
		final SqmQuerySpec<Object[]> sqmQuerySpec = new SqmQuerySpec<>( nodeBuilder );
		sqmQuerySpec.setFromClause( new SqmFromClause( 1 ) );
		sqmQuerySpec.addRoot( sqmStatement.getTarget() );
		sqmQuerySpec.setSelectClause( new SqmSelectClause( false, 1, sqmQuerySpec.nodeBuilder() ) );
		entityDescriptor.getIdentifierMapping()
				.forEachSelectable( 0, (selectionIndex, selectableMapping) ->
						sqmQuerySpec.getSelectClause().addSelection(
								SelectableMappingExpressionConverter.forSelectableMapping(
										sqmStatement.getTarget(),
										selectableMapping
								)
						));
		sqmQuerySpec.setWhereClause( sqmStatement.getWhereClause() );

		return new SqmSelectStatement<>(
				sqmQuerySpec,
				Object[].class,
				SqmQuerySource.CRITERIA,
				nodeBuilder
		);
	}

	/**
	 * Centralized selection of ids matching the restriction of the DELETE
	 * or UPDATE SQM query
	 */
	public static CacheableSqmInterpretation<SelectStatement, JdbcSelect> createMatchingIdsSelect(
			SqmDeleteOrUpdateStatement<?> sqmMutationStatement,
			DomainParameterXref domainParameterXref,
			DomainQueryExecutionContext executionContext,
			MutableObject<JdbcParameterBindings> firstJdbcParameterBindingsConsumer) {
		final SessionFactoryImplementor factory = executionContext.getSession().getFactory();

		final EntityMappingType entityDescriptor =
				factory.getMappingMetamodel()
						.getEntityDescriptor( sqmMutationStatement.getTarget().getModel().getHibernateEntityName() );
		final SqmSelectStatement<?> sqmSelectStatement =
				generateMatchingIdSelectStatement( sqmMutationStatement, entityDescriptor );

		final SqmTranslator<SelectStatement> translator = factory.getQueryEngine()
				.getSqmTranslatorFactory()
				.createSelectTranslator(
						new SqmTranslationRequest.Select(
								sqmSelectStatement,
								executionContext.getQueryOptions(),
								domainParameterXref,
								executionContext.getQueryParameterBindings(),
								executionContext.getSession().getLoadQueryInfluencers(),
								factory.getSqlTranslationEngine(),
								true
						)
				);
		final SqmTranslation<SelectStatement> translation = translator.translate();
		final JdbcServices jdbcServices = factory.getJdbcServices();
		final JdbcEnvironment jdbcEnvironment = jdbcServices.getJdbcEnvironment();
		final SqlAstTranslator<JdbcSelect> sqlAstSelectTranslator = jdbcEnvironment
				.getSqlAstTranslatorFactory()
				.buildTranslator( new SqlAstTranslationRequest.Select( factory, translation.getSqlAst() ) );

		final Map<QueryParameterImplementor<?>, Map<SqmParameter<?>, List<JdbcParametersList>>> jdbcParamsXref =
				SqmUtil.generateJdbcParamsXref( domainParameterXref, translator );
		final JdbcParameterBindings jdbcParameterBindings = SqmUtil.createJdbcParameterBindings(
				executionContext.getQueryParameterBindings(),
				domainParameterXref,
				jdbcParamsXref,
				new SqmParameterMappingModelResolutionAccess() {
					@Override @SuppressWarnings("unchecked")
					public <T> MappingModelExpressible<T> getResolvedMappingModelType(SqmParameter<T> parameter) {
						return (MappingModelExpressible<T>) translation.getSqmParameterMappingModelTypeResolutions()
								.get( parameter );
					}
				}
				,
				executionContext.getSession()
		);
		final LockOptions lockOptions = executionContext.getQueryOptions().getLockOptions().makeCopy();
		final LockMode lockMode = lockOptions.getLockMode();
		// Acquire a WRITE lock for the rows that are about to be modified
		lockOptions.setLockMode( LockMode.WRITE );
		// Visit the table joins and reset the lock mode if we encounter OUTER joins that are not supported
		final var outerJoinLocking = jdbcEnvironment.getDialect().getLockingSupport().getMetadata().getOuterJoinLockingType();
		if ( outerJoinLocking == OuterJoinLockingType.UNSUPPORTED
				|| outerJoinLocking == OuterJoinLockingType.NON_NULL_TARGETS ) {
			translation.getSqlAst().getQuerySpec().getFromClause().visitTableJoins(
					tableJoin -> {
						if ( tableJoin.isInitialized() && tableJoin.getJoinType() != SqlAstJoinType.INNER ) {
							lockOptions.setLockMode( lockMode );
						}
					}
			);
		}
		firstJdbcParameterBindingsConsumer.set( jdbcParameterBindings );
		return new CacheableSqmInterpretation<>(
				translation.getSqlAst(),
				sqlAstSelectTranslator.translate( jdbcParameterBindings, executionContext.getQueryOptions() ),
				jdbcParamsXref,
				translation.getSqmParameterMappingModelTypeResolutions()
		);
	}

	/**
	 * Centralized selection of ids matching the restriction of the DELETE
	 * or UPDATE SQM query
	 */
	public static List<Object> selectMatchingIds(
			SqmDeleteOrUpdateStatement<?> sqmMutationStatement,
			DomainParameterXref domainParameterXref,
			DomainQueryExecutionContext executionContext) {
		final MutableObject<JdbcParameterBindings> jdbcParameterBindings = new MutableObject<>();
		final CacheableSqmInterpretation<SelectStatement, JdbcSelect> interpretation =
				createMatchingIdsSelect( sqmMutationStatement, domainParameterXref, executionContext, jdbcParameterBindings );
		return selectMatchingIds( interpretation, jdbcParameterBindings.get(), executionContext );
	}

	public static List<Object> selectMatchingIds(
			CacheableSqmInterpretation<SelectStatement, JdbcSelect> interpretation,
			JdbcParameterBindings jdbcParameterBindings,
			DomainQueryExecutionContext executionContext) {
		final RowTransformer<?> rowTransformer;
		if ( interpretation.statement().getDomainResultDescriptors().size() == 1 ) {
			rowTransformer = RowTransformerSingularReturnImpl.instance();
		}
		else {
			rowTransformer = RowTransformerArrayImpl.instance();
		}
		//noinspection unchecked
		return executionContext.getSession().getFactory().getJdbcServices().getJdbcSelectExecutor().list(
				interpretation.jdbcOperation(),
				jdbcParameterBindings,
				SqmJdbcExecutionContextAdapter.omittingLockingAndPaging( executionContext ),
				(RowTransformer<Object>) rowTransformer,
				ListResultsConsumer.UniqueSemantic.FILTER
		);
	}

}
