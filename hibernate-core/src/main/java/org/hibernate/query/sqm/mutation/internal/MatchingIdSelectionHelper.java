package org.hibernate.query.sqm.mutation.internal;

import org.hibernate.dialect.lock.spi.LockingSupport.MutationLocking;
import org.hibernate.dialect.lock.spi.OuterJoinLockingType;
import org.hibernate.dialect.sql.ast.spi.MutationKind;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;
import org.hibernate.engine.jdbc.env.spi.JdbcEnvironment;
import org.hibernate.engine.jdbc.spi.JdbcServices;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.internal.util.MutableObject;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.transform.spi.ColumnValueTransformer;
import org.hibernate.metamodel.mapping.transform.spi.ColumnValueTransformer.Equality;
import org.hibernate.metamodel.model.domain.EntityDomainType;
import org.hibernate.query.spi.DomainQueryExecutionContext;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.query.sqm.spi.NodeBuilder;
import org.hibernate.query.sqm.spi.SqmQuerySource;
import org.hibernate.query.sqm.internal.CacheableSqmInterpretation;
import org.hibernate.query.sqm.internal.DomainParameterXref;
import org.hibernate.query.sqm.internal.SqmJdbcExecutionContextAdapter;
import org.hibernate.query.sqm.internal.SqmUtil;
import org.hibernate.query.sqm.sql.spi.SqmTranslation;
import org.hibernate.query.sqm.sql.spi.SqmTranslator;
import org.hibernate.query.sqm.sql.spi.SqmTranslationRequest;
import org.hibernate.query.sqm.tree.spi.SqmDeleteOrUpdateStatement;
import org.hibernate.query.sqm.tree.spi.SqmStatement;
import org.hibernate.query.sqm.tree.spi.delete.SqmDeleteStatement;
import org.hibernate.query.sqm.tree.spi.from.SqmFromClause;
import org.hibernate.query.sqm.tree.spi.select.SqmQuerySpec;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectClause;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectStatement;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.internal.ColumnQualifierCollectorSqlAstWalker;
import org.hibernate.sql.ast.spi.SqlAstNode;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.expression.Star;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.QueryPartTableGroup;
import org.hibernate.sql.ast.spi.query.from.SqlAstJoinType;
import org.hibernate.sql.ast.spi.query.from.StandardTableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.TableGroupJoin;
import org.hibernate.sql.ast.spi.query.from.TableReference;
import org.hibernate.sql.ast.spi.query.from.TableReferenceJoin;
import org.hibernate.sql.ast.spi.query.from.UnionTableReference;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.predicate.ExistsPredicate;
import org.hibernate.sql.ast.spi.query.predicate.FilterPredicate;
import org.hibernate.sql.ast.spi.query.predicate.GroupedPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Junction;
import org.hibernate.sql.ast.spi.query.predicate.NullnessPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.ast.spi.transform.ExpressionReplacementWalker;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;
import org.hibernate.sql.exec.spi.JdbcSelect;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.results.graph.basic.BasicResult;
import org.hibernate.sql.results.internal.RowTransformerArrayImpl;
import org.hibernate.sql.results.internal.RowTransformerSingularReturnImpl;
import org.hibernate.sql.results.internal.SqlSelectionImpl;
import org.hibernate.sql.results.spi.ListResultsConsumer;
import org.hibernate.sql.results.spi.RowTransformer;
import org.jboss.logging.Logger;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.function.UnaryOperator;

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
		return createMatchingIdSelection( entity, group, queryRoot, restriction, null );
	}

	private static QuerySpec createMatchingIdSelection(
			EntityMappingType entity,
			TableGroup group,
			boolean queryRoot,
			@Nullable Predicate restriction,
			@Nullable List<DomainResult<?>> results
	) {
		final var query = new QuerySpec( queryRoot, 1 );
		query.getFromClause().addRoot( group );
		query.getSelectClause().makeDistinct( group.hasRealJoins() );
		entity.getIdentifierMapping().forEachSelectable( (index, selectable) -> {
			final var table = group.resolveTableReference(
					group.getNavigablePath(),
					selectable.getContainingTableExpression()
			);
			// The inline strategy needs the domain value when reading the ID back into Java.
			final var column = results == null
					? matchingIdColumn( table, selectable )
					: new ColumnReference( table, selectable );
			if ( results != null ) {
				results.add( new BasicResult<>( index, null, column.getJdbcMapping() ) );
			}
			query.getSelectClause().addSqlSelection( new SqlSelectionImpl( index, column ) );
		} );
		query.applyPredicate( restriction );
		return query;
	}

	/// Lock the rows while testing the original predicate, before subsequent
	/// statements use the identifiers or any values computed by the selection.
	public static QuerySpec lockMatchingRows(
			QuerySpec query,
			SqmStatement<?> mutation,
			SessionFactoryImplementor factory
	) {
		final var kind = mutation instanceof SqmDeleteStatement<?> ? MutationKind.DELETE : MutationKind.UPDATE;
		final var locking = factory.getJdbcServices().getDialect().getLockingSupport();
		final var target = query.getFromClause().getRoots().get( 0 );
		final var strategy = locking.getMutationLocking( kind );
		if ( strategy == MutationLocking.NONE ) {
			return query;
		}
		if ( strategy == MutationLocking.TABLE_HINT || strategy.isStatementLevel() ) {
			query.applyMutationLock( target, kind );
			return query;
		}
		if ( !( target.getPrimaryTableReference() instanceof NamedTableReference primary ) ) {
			return query;
		}
		final boolean union = primary instanceof UnionTableReference reference && reference.isDerivedTable();
		final boolean cursor = strategy == MutationLocking.CURSOR;
		if ( cursor && query.getSelectClause().isDistinct() ) {
			return lockingCursor( query, target, primary, union, kind, factory );
		}
		if ( union ) {
			lockUnionMembers( query, target, kind, cursor ? query : null, factory );
			return query;
		}
		if ( cursor ) {
			applyCursorLock( query, target, kind );
			return query;
		}
		// An optional secondary row required by the predicate is effectively
		// an inner join. Make it explicit so it can also be locked.
		final var checks = new Junction();
		final var joins = target.getTableReferenceJoins();
		for ( int i = 0; i < joins.size(); i++ ) {
			final var join = joins.get( i );
			final var table = join.getJoinedTableReference();
			if ( join.getJoinType() == SqlAstJoinType.LEFT
					&& requiresRow( query.getWhereClauseRestrictions(), table ) ) {
				joins.set( i, new TableReferenceJoin( true, table, join.getPredicate() ) );
			}
			else if ( join.getJoinType() == SqlAstJoinType.LEFT
					&& locking.getMetadata().getOuterJoinLockingType() != OuterJoinLockingType.FULL
					&& locking.getMetadata().getOuterJoinLockingType() != OuterJoinLockingType.IDENTIFIED ) {
				final var check = lockOptionalRow( query.getWhereClauseRestrictions(), target, join, kind, factory );
				checks.add( check );
			}
		}
		if ( !checks.isEmpty() ) {
			query.applyPredicate( checks );
		}
		query.applyMutationLock( target, kind );
		if ( !query.getSelectClause().isDistinct() ) {
			return query;
		}

		// FOR UPDATE cannot be applied to DISTINCT. Deduplicate after locking,
		// retaining all projections, including the statement id and assignments.
		query.getSelectClause().makeDistinct( false );
		final var locked = derivedTable( query, factory );
		final var distinct = new QuerySpec( query.isRoot(), 1 );
		distinct.getFromClause().addRoot( locked );
		distinct.getSelectClause().makeDistinct( true );
		// The inline strategy reads these columns via JDBC, so each needs a result position and type.
		final var table = locked.getPrimaryTableReference();
		final var selections = query.getSelectClause().getSqlSelections();
		for ( int i = 0; i < selections.size(); i++ ) {
			final var column = new ColumnReference(
					table,
					table.getColumnNames().get( i ),
					selections.get( i ).getExpressionType().getSingleJdbcMapping()
			);
			distinct.getSelectClause().addSqlSelection( new SqlSelectionImpl( i, column ) );
		}
		return distinct;
	}

	// Test the locked value in WHERE. A failed ON condition would make a
	// changed row reappear as a null-extended row.
	private static Predicate lockOptionalRow(
			@Nullable Predicate restriction,
			TableGroup target,
			TableReferenceJoin join,
			MutationKind kind,
			SessionFactoryImplementor factory
	) {
		final var table = join.getJoinedTableReference();
		final var check = new Junction( Junction.Nature.DISJUNCTION );
		final var entity = (EntityMappingType) target.getModelPart();
		entity.visitConstraintOrderedTables( (name, columns) -> {
			if ( table.getTableExpression().equals( name ) ) {
				columns.get().accept( (index, column) -> {
					if ( index == 0 ) {
						check.add( new NullnessPredicate( matchingIdColumn( table, column ) ) );
					}
				} );
			}
		} );
		// Reuse the alias in the subquery so references to this table
		// read the locked row. Other aliases still refer to the outer row.
		final var recheck = recheckPredicate( restriction, part ->
				ColumnQualifierCollectorSqlAstWalker.determineColumnQualifiers( part )
						.contains( table.getIdentificationVariable() ) ? part : null );
		check.add( lockedRow( target, table, join.getPredicate(), recheck, kind, factory ) );
		return check;
	}

	private static QueryPartTableGroup derivedTable(QuerySpec query, SessionFactoryImplementor factory) {
		final List<String> names = new ArrayList<>();
		for ( int i = 0; i < query.getSelectClause().getSqlSelections().size(); i++ ) {
			names.add( "c" + i );
		}
		return new QueryPartTableGroup(
				new NavigablePath( "locked_" ),
				null,
				new SelectStatement( query.asSubQuery() ),
				"locked_",
				names,
				false,
				true,
				factory
		);
	}

	// Locking a UNION itself is either illegal or ineffective. Match the
	// current physical row of each identifier in the hierarchy.
	private static void lockUnionMembers(
			QuerySpec query,
			TableGroup target,
			MutationKind kind,
			@Nullable QuerySpec cursor,
			SessionFactoryImplementor factory
	) {
		final var entity = (EntityMappingType) target.getModelPart();
		final var members = new Junction( Junction.Nature.DISJUNCTION );
		final List<ColumnReference> locks = new ArrayList<>();
		final var primary = target.getPrimaryTableReference();
		final var restriction = query.getWhereClauseRestrictions();
		entity.visitConstraintOrderedTables( (table, columns) -> {
			final int index = locks.size();
			final var member = new NamedTableReference( table, "member_" + index );
			final var key = new Junction();
			columns.get().accept( (i, column) -> {
				final var id = matchingIdColumn( member, column );
				if ( i == 0 ) {
					locks.add( id );
				}
				key.add( new ComparisonPredicate(
						id,
						ComparisonOperator.EQUAL,
						matchingIdColumn( primary, entity.getIdentifierMapping().getSelectable( i ) )
				) );
			} );
			// A temporal table may contain older revisions with the same id.
			// Restrict the join itself so it cannot multiply the rows of the union.
			entity.getEntityPersister().getRowLocator().forEachNullRestriction(
					table,
					column -> key.add( new NullnessPredicate( new ColumnReference( member, column ) ) )
			);
			final var recheck = memberRestriction( restriction, entity, primary, member );
			if ( cursor != null ) {
				target.addTableGroupJoin( new TableGroupJoin(
						target.getNavigablePath(),
						SqlAstJoinType.LEFT,
						physicalTable( target, member, factory ),
						key
				) );
				final var check = new Junction();
				check.add( new NullnessPredicate( locks.get( index ), true ) );
				if ( recheck != null ) {
					check.add( recheck );
				}
				members.add( check );
			}
			else {
				members.add( lockedRow( target, member, key, recheck, kind, factory ) );
			}
		} );
		query.applyPredicate( members );
		if ( cursor != null ) {
			cursor.applyMutationLock( target, kind, locks );
		}
	}

	// Only recheck conjuncts which depend on the row we locked. Keep a
	// disjunction intact, since either branch may become true after waiting.
	private static @Nullable Predicate recheckPredicate(
			@Nullable Predicate predicate,
			UnaryOperator<Predicate> recheck
	) {
		if ( predicate instanceof Junction junction && junction.getNature() == Junction.Nature.CONJUNCTION ) {
			final var checks = new Junction();
			for ( var part : junction.getPredicates() ) {
				final var check = recheckPredicate( part, recheck );
				if ( check != null ) {
					checks.add( check );
				}
			}
			return checks.isEmpty() ? null : checks;
		}
		return predicate == null ? null : recheck.apply( predicate );
	}

	// Bind mapped attributes to the physical row. Synthetic columns such
	// as the discriminator and columns of siblings belong to the UNION.
	private static @Nullable Predicate memberRestriction(
			@Nullable Predicate predicate,
			EntityMappingType entity,
			TableReference union,
			NamedTableReference member
	) {
		if ( predicate == null ) {
			return null;
		}
		final var columns = new HashSet<String>();
		final var mapping = entity.getSubMappingTypes().stream()
				.filter( type -> member.getTableExpression().equals( type.getEntityPersister().getRootTableName() ) )
				.findFirst().orElse( entity );
		mapping.visitAttributeMappings( attribute -> attribute.forEachSelectable(
				(i, column) -> columns.add( column.getSelectionExpression() )
		) );
		final var walker = new ExpressionReplacementWalker() {
			@Override
			@SuppressWarnings("unchecked")
			protected <X extends SqlAstNode> X replaceExpression(X expression) {
				if ( expression instanceof ColumnReference column
						&& union.getIdentificationVariable().equals( column.getQualifier() )
						&& columns.contains( column.getColumnExpression() ) ) {
					return (X) new ColumnReference(
							member,
							column.getColumnExpression(),
							false,
							column.getValueTransformer(),
							column.getJdbcMapping()
					);
				}
				return expression;
			}

			@Override
			public void visitSelectStatement(SelectStatement statement) {
				keepExpression( statement );
			}

			@Override
			public void visitFilterPredicate(FilterPredicate filter) {
				keepExpression( filter );
			}
		};
		return recheckPredicate( predicate, part -> {
			final var rewritten = walker.replaceExpressions( part );
			return rewritten == part ? null : rewritten;
		} );
	}

	private static ExistsPredicate lockedRow(
			TableGroup target,
			NamedTableReference table,
			Predicate key,
			@Nullable Predicate restriction,
			MutationKind kind,
			SessionFactoryImplementor factory
	) {
		final var row = new QuerySpec( false, 1 );
		final var group = physicalTable( target, table, factory );
		row.getFromClause().addRoot( group );
		row.getSelectClause().addSqlSelection( Star.INSTANCE );
		// The join predicate is also used by the outer query.
		final var condition = new Junction();
		condition.add( key );
		if ( restriction != null ) {
			condition.add( restriction );
		}
		row.applyPredicate( condition );
		row.applyMutationLock( group, kind );
		return new ExistsPredicate( row, false, null );
	}

	private static StandardTableGroup physicalTable(
			TableGroup target,
			NamedTableReference table,
			SessionFactoryImplementor factory
	) {
		return new StandardTableGroup(
				true,
				target.getNavigablePath(),
				(EntityMappingType) target.getModelPart(),
				table.getIdentificationVariable(),
				table,
				null,
				factory
		);
	}

	// A cursor over multiple tables may require explicit FOR UPDATE OF
	// columns. Include only physical tables present in the locking query,
	// using each table's own key even when the join columns are renamed.
	private static void applyCursorLock(QuerySpec query, TableGroup target, MutationKind kind) {
		final var tables = new HashMap<String, TableReference>();
		final var primary = target.getPrimaryTableReference();
		tables.put( primary.getTableId(), primary );
		for ( var join : target.getTableReferenceJoins() ) {
			final var table = join.getJoinedTableReference();
			tables.put( table.getTableId(), table );
		}
		final var locks = new ArrayList<ColumnReference>();
		final var entity = (EntityMappingType) target.getModelPart();
		entity.visitConstraintOrderedTables( (name, columns) -> {
			final var table = tables.get( name );
			if ( table != null ) {
				columns.get().accept( (index, column) -> {
					if ( index == 0 ) {
						locks.add( matchingIdColumn( table, column ) );
					}
				} );
			}
		} );
		query.applyMutationLock( target, kind, locks );
	}

	// A DISTINCT view freezes the values seen before the cursor acquired
	// its locks. Use a semijoin to retain one row per matching identifier
	// while keeping the target tables in the locking query block.
	private static QuerySpec lockingCursor(
			QuerySpec query,
			TableGroup target,
			NamedTableReference primary,
			boolean union,
			MutationKind kind,
			SessionFactoryImplementor factory
	) {
		final var root = new StandardTableGroup(
				true,
				target.getNavigablePath(),
				(EntityMappingType) target.getModelPart(),
				primary.getIdentificationVariable(),
				primary,
				false,
				null,
				name -> false,
				null,
				factory
		);
		target.getTableReferenceJoins().forEach( root::addTableReferenceJoin );
		final var cursor = new QuerySpec( query.isRoot(), 1 );
		cursor.getFromClause().addRoot( root );
		query.getSelectClause().getSqlSelections().forEach( cursor.getSelectClause()::addSqlSelection );
		if ( union ) {
			lockUnionMembers( query, root, kind, cursor, factory );
		}
		else {
			applyCursorLock( cursor, root, kind );
		}

		// Anchor the joins to a single row to preserve outer join semantics.
		final var one = new QueryLiteral<>( 1, factory.getTypeConfiguration().getBasicTypeForJavaType( Integer.class ) );
		final var singleRow = new QuerySpec( false );
		singleRow.getSelectClause().addSqlSelection( one );
		final var matches = derivedTable( singleRow, factory );
		target.getTableGroupJoins().forEach( matches::addTableGroupJoin );
		target.getNestedTableGroupJoins().forEach( matches::addNestedTableGroupJoin );
		final var subquery = new QuerySpec( false, 1 );
		subquery.getFromClause().addRoot( matches );
		subquery.getSelectClause().addSqlSelection( one );
		subquery.applyPredicate( query.getWhereClauseRestrictions() );
		cursor.applyPredicate( new ExistsPredicate( subquery, false, null ) );
		return cursor;
	}

	private static boolean requiresRow(@Nullable Predicate predicate, NamedTableReference table) {
		if ( predicate instanceof GroupedPredicate grouped ) {
			return requiresRow( grouped.getSubPredicate(), table );
		}
		if ( predicate instanceof Junction junction ) {
			final var parts = junction.getPredicates();
			return junction.getNature() == Junction.Nature.CONJUNCTION
					? parts.stream().anyMatch( part -> requiresRow( part, table ) )
					: !parts.isEmpty() && parts.stream().allMatch( part -> requiresRow( part, table ) );
		}
		if ( predicate instanceof NullnessPredicate nullness ) {
			return nullness.isNegated() && isColumnOf( nullness.getExpression(), table );
		}
		return predicate instanceof ComparisonPredicate comparison
				&& comparison.getOperator() != ComparisonOperator.DISTINCT_FROM
				&& comparison.getOperator() != ComparisonOperator.NOT_DISTINCT_FROM
				&& ( isColumnOf( comparison.getLeftHandExpression(), table )
					|| isColumnOf( comparison.getRightHandExpression(), table ) );
	}

	private static boolean isColumnOf(Expression expression, NamedTableReference table) {
		final var column = expression.getColumnReference();
		return column != null
				&& !column.isColumnExpressionFormula()
				&& column.getValueTransformer() == null
				&& table.getIdentificationVariable().equals( column.getQualifier() );
	}

	/// Select the matching keys for a data-modifying CTE.
	public static SelectStatement generateMatchingIdSelectStatement(
			EntityMappingType targetEntityDescriptor,
			SqmDeleteOrUpdateStatement<?> sqmStatement,
			QuerySpec outerQuery,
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
				true,
				restriction
		);

		final var factory = executionContext.getSession().getFactory();
		final var kind = sqmStatement instanceof SqmDeleteStatement<?> ? MutationKind.DELETE : MutationKind.UPDATE;
		final var locking = factory.getJdbcServices().getDialect().getLockingSupport();
		if ( locking.getMutationLocking( kind ).isStatementLevel() ) {
			outerQuery.applyMutationLock( mutatingTableGroup, kind );
			return new SelectStatement( idSelectionQuery );
		}
		return new SelectStatement( lockMatchingRows( idSelectionQuery, sqmStatement, factory ) );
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
		return createMatchingIdsSelect(
				sqmMutationStatement,
				domainParameterXref,
				executionContext,
				firstJdbcParameterBindingsConsumer,
				List.of()
		);
	}

	public static CacheableSqmInterpretation<SelectStatement, JdbcSelect> createMatchingIdsSelect(
			SqmDeleteOrUpdateStatement<?> sqmMutationStatement,
			DomainParameterXref domainParameterXref,
			DomainQueryExecutionContext executionContext,
			MutableObject<JdbcParameterBindings> firstJdbcParameterBindingsConsumer,
			List<SelectableMapping> optionalTableKeys
	) {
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
		final var parameters = new MutationTranslation.Parameters(
				domainParameterXref,
				SqmUtil.generateJdbcParamsXref( domainParameterXref, translator ),
				translation.getSqmParameterMappingModelTypeResolutions()
		);
		return createMatchingIdsSelect(
				sqmMutationStatement,
				translation.getSqlAst(),
				parameters,
				executionContext,
				firstJdbcParameterBindingsConsumer,
				optionalTableKeys
		);
	}

	public static CacheableSqmInterpretation<SelectStatement, JdbcSelect> createMatchingIdsSelect(
			MutationTranslation translation,
			DomainQueryExecutionContext context,
			MutableObject<JdbcParameterBindings> firstBindings,
			List<SelectableMapping> optionalTableKeys
	) {
		final var converter = translation.converter();
		final var entity = converter.getMutatingEntityDescriptor();
		final var group = converter.getMutatingTableGroup();
		// Assigning an inherited attribute can introduce a join to the root.
		// Avoid locking the root when the subclass alone supplies the keys and restriction.
		final var joins = group.getTableReferenceJoins();
		final var idGroup = optionalTableKeys.isEmpty()
				&& group.getTableGroupJoins().isEmpty() && group.getNestedTableGroupJoins().isEmpty()
				&& joins.size() == 1 && joins.get( 0 ).getJoinedTableReference().getTableExpression()
						.equals( entity.getEntityPersister().getRootTableName() )
				&& group.getPrimaryTableReference() instanceof NamedTableReference primary
				&& !( primary instanceof UnionTableReference )
				&& primary.getTableExpression().equals( entity.getIdentifierMapping().getContainingTableExpression() )
				&& ColumnReferenceCheckingSqlAstWalker.canUseDirectRestriction( primary, translation.restriction() )
					? physicalTable( group, primary, context.getSession().getFactory() )
					: group;
		final var results = new ArrayList<DomainResult<?>>();
		final var query = createMatchingIdSelection(
				entity,
				idGroup,
				true,
				translation.restriction(),
				results
		);
		return createMatchingIdsSelect(
				translation.statement(),
				new SelectStatement( query, results ),
				translation.parameters(),
				context,
				firstBindings,
				optionalTableKeys
		);
	}

	private static CacheableSqmInterpretation<SelectStatement, JdbcSelect> createMatchingIdsSelect(
			SqmDeleteOrUpdateStatement<?> sqmMutationStatement,
			SelectStatement original,
			MutationTranslation.Parameters parameters,
			DomainQueryExecutionContext executionContext,
			MutableObject<JdbcParameterBindings> firstJdbcParameterBindingsConsumer,
			List<SelectableMapping> optionalTableKeys
	) {
		final var factory = executionContext.getSession().getFactory();
		final var query = original.getQuerySpec();
		final var results = optionalTableKeys.isEmpty()
				? original.getDomainResultDescriptors()
				: new ArrayList<>( original.getDomainResultDescriptors() );
		for ( var column : optionalTableKeys ) {
			final var group = query.getFromClause().getRoots().get( 0 );
			final var table = column.getContainingTableExpression();
			final var reference = group.resolveTableReference( group.getNavigablePath(), table );
			final var key = matchingIdColumn( reference, column );
			final int index = query.getSelectClause().getSqlSelections().size();
			query.getSelectClause().addSqlSelection( new SqlSelectionImpl( index, key ) );
			results.add( new BasicResult<>( index, table, key.getJdbcMapping() ) );
		}
		final var locked = lockMatchingRows( query, sqmMutationStatement, factory );
		final var selection = locked == query && optionalTableKeys.isEmpty()
				? original
				: new SelectStatement( original, locked, results );
		final JdbcServices jdbcServices = factory.getJdbcServices();
		final JdbcEnvironment jdbcEnvironment = jdbcServices.getJdbcEnvironment();
		final SqlAstTranslator<JdbcSelect> sqlAstSelectTranslator = jdbcEnvironment
				.getSqlAstTranslatorFactory()
				.buildTranslator( new SqlAstTranslationRequest.Select( factory, selection ) );

		final var jdbcParameterBindings = parameters.bind( executionContext );
		firstJdbcParameterBindingsConsumer.set( jdbcParameterBindings );
		return new CacheableSqmInterpretation<>(
				selection,
				sqlAstSelectTranslator.translate( jdbcParameterBindings, executionContext.getQueryOptions() ),
				parameters.jdbcParamsXref(),
				parameters.mappingTypes(),
				parameters.xref()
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
