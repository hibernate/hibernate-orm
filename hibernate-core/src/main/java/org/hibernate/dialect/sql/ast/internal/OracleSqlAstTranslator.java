package org.hibernate.dialect.sql.ast.internal;

import java.util.ArrayList;
import java.util.List;

import org.hibernate.AssertionFailure;
import org.hibernate.LockOptions;
import org.hibernate.Locking;
import org.hibernate.SPI;
import org.hibernate.dialect.sql.ast.spi.DerivedTableRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.InsertConflictRenderingPlan;
import org.hibernate.dialect.sql.ast.spi.InsertConflictRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.PaginationRenderingPlan;
import org.hibernate.dialect.sql.ast.spi.PaginationRenderingRequest;
import org.hibernate.dialect.sql.ast.spi.PaginationRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.QueryMutationRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslatorWithMerge;
import org.hibernate.dialect.sql.ast.spi.StandardQueryMutationRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.StandardDerivedTableRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.StandardInsertConflictRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.SetReturningFunctionRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.SelectItemReferenceStrategy;
import org.hibernate.dialect.sql.ast.spi.StandardSetReturningFunctionRenderingSupport;
import org.hibernate.dialect.type.internal.OracleArrayJdbcType;
import org.hibernate.metamodel.mapping.EmbeddableValuedModelPart;
import org.hibernate.metamodel.mapping.EntityIdentifierMapping;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.JdbcMappingContainer;
import org.hibernate.metamodel.mapping.SqlTypedMapping;
import org.hibernate.query.IllegalQueryOperationException;
import org.hibernate.query.sqm.CastType;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.query.common.FetchClauseType;
import org.hibernate.query.common.FrameExclusion;
import org.hibernate.query.common.FrameKind;
import org.hibernate.sql.ast.spi.query.expression.CastTarget;
import org.hibernate.sql.ast.spi.translation.Clause;
import org.hibernate.sql.ast.spi.translation.SqlAstNodeRenderingMode;
import org.hibernate.sql.ast.spi.query.select.SqlSelection;
import org.hibernate.sql.ast.spi.Statement;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;
import org.hibernate.sql.ast.spi.query.cte.CteMaterialization;
import org.hibernate.sql.ast.spi.query.cte.CteStatement;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.FunctionExpression;
import org.hibernate.sql.ast.spi.query.expression.Literal;
import org.hibernate.sql.ast.spi.query.expression.Over;
import org.hibernate.sql.ast.spi.query.expression.SqlTuple;
import org.hibernate.sql.ast.spi.query.expression.SqlTupleContainer;
import org.hibernate.sql.ast.spi.query.expression.Summarization;
import org.hibernate.sql.ast.spi.query.from.FromClause;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.from.UnionTableGroup;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.ast.spi.query.predicate.InArrayPredicate;
import org.hibernate.sql.ast.spi.query.predicate.InListPredicate;
import org.hibernate.sql.ast.spi.query.predicate.InSubQueryPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.select.QueryGroup;
import org.hibernate.sql.ast.spi.query.select.QueryPart;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectClause;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.ast.spi.query.select.SortSpecification;
import org.hibernate.sql.ast.spi.query.update.Assignment;
import org.hibernate.sql.exec.spi.JdbcOperation;
import org.hibernate.sql.ast.spi.model.ColumnValueBinding;
import org.hibernate.sql.ast.spi.model.OptionalTableUpdate;
import org.hibernate.sql.results.internal.SqlSelectionImpl;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.jdbc.JdbcType;

/**
 * A SQL AST translator for Oracle.
 *
 * @author Christian Beikov
 * @author Loïc Lefèvre
 */
public class OracleSqlAstTranslator<T extends JdbcOperation> extends SqlAstTranslatorWithMerge<T> {

	public OracleSqlAstTranslator(SqlAstTranslationRequest<? extends Statement, T> request) {
		super( request );
	}

	@Override
	protected NestedJoinCorrelation getNestedJoinCorrelation() {
		// Prevent Oracle from merging the lateral query back into a join that loses matching rows.
		return NestedJoinCorrelation.LATERAL_WITH_OFFSET;
	}

	@Override
	@SPI({ SPI.Role.IMPLEMENT, SPI.Role.SUPPLY })
	protected SelectItemReferenceStrategy getGroupBySelectItemReferenceStrategy() {
		return getDialect().getVersion().isSameOrAfter( 23 )
				? SelectItemReferenceStrategy.ALIAS
				: SelectItemReferenceStrategy.EXPRESSION;
	}

	@Override
	protected boolean usesInsertRowCountParameter(InsertSelectStatement statement) {
		return statement.getSourceSelectStatement() instanceof QuerySpec query && query.getMutationLock() != null;
	}

	@Override
	protected void renderInsertStatement(
			InsertSelectStatement statement,
			InsertConflictRenderingPlan conflictPlan
	) {
		if ( !usesInsertRowCountParameter( statement ) ) {
			super.renderInsertStatement( statement, conflictPlan );
			return;
		}

		// Oracle permits FOR UPDATE only on a top-level select. Fetch and
		// stage the locked rows in bounded arrays in a single database call.
		appendSql( "declare cursor matching_ is " );
		renderCursorQuery( statement.getSourceSelectStatement().getFirstQuerySpec() );
		appendSql( "; type rows_ is table of matching_%rowtype; batch_ rows_; n_ number := 0;" );
		appendSql( " begin open matching_; loop fetch matching_ bulk collect into batch_ limit 512;" );
		appendSql( " exit when batch_.count = 0; forall i in 1..batch_.count " );
		renderCursorInsert( statement, "batch_(i)" );
		appendSql( "; n_ := n_ + sql%rowcount; end loop; close matching_; ? := n_; end;" );
	}

	@Override
	protected InsertConflictRenderingSupport getInsertConflictRenderingSupport() {
		return StandardInsertConflictRenderingSupport.MERGE;
	}

	@Override
	protected QueryMutationRenderingSupport getQueryMutationRenderingSupport() {
		return StandardQueryMutationRenderingSupport.INLINE_VIEW;
	}

	@Override
	protected void renderMergeUpdateClause(List<Assignment> assignments, Predicate wherePredicate) {
		appendSql( " then update" );
		renderSetClause( assignments );
		visitWhereClause( wherePredicate );
	}

	@Override
	protected void renderDmlTargetTableExpression(NamedTableReference tableReference) {
		super.renderDmlTargetTableExpression( tableReference );
		if ( getCurrentClause() != Clause.INSERT ) {
			renderTableReferenceIdentificationVariable( tableReference );
		}
	}

	@Override
	protected void renderInArrayPredicate(InArrayPredicate inArrayPredicate) {
		// column in (select column_value from(?) )
		inArrayPredicate.getTestExpression().accept( this );
		appendSql( " in (select column_value from table(" );
		inArrayPredicate.getArrayParameter().accept( this );
		appendSql( "))" );
	}

	@Override
	protected void renderCteSelectHint(CteStatement cte) {
		if ( cte.getMaterialization() == CteMaterialization.MATERIALIZED ) {
			appendSql( "/*+ materialize */ " );
		}
	}

	@Override
	protected LockStrategy determineLockingStrategy(
			QuerySpec querySpec,
			Locking.FollowOn followOnStrategy) {
		if ( followOnStrategy == Locking.FollowOn.FORCE ) {
			return LockStrategy.FOLLOW_ON;
		}

		LockStrategy strategy = super.determineLockingStrategy( querySpec, followOnStrategy );

		// Oracle doesn't support locks with set operators either; the base handles a
		// query spec within a query group, this handles a union table group in the FROM clause.
		// See https://docs.oracle.com/cd/B19306_01/server.102/b14200/statements_10002.htm#i2066346
		if ( strategy != LockStrategy.FOLLOW_ON && hasSetOperations( querySpec ) ) {
			if ( followOnStrategy == Locking.FollowOn.DISALLOW ) {
				throw new IllegalQueryOperationException( "Locking with set operators is not supported" );
			}
			else if ( followOnStrategy == Locking.FollowOn.IGNORE ) {
				strategy = LockStrategy.NONE;
			}
			else {
				strategy = LockStrategy.FOLLOW_ON;
			}
		}

		if ( strategy != LockStrategy.FOLLOW_ON
				&& needsLockingWrapper( querySpec, followOnStrategy )
				&& !canApplyLockingWrapper( querySpec ) ) {
			if ( followOnStrategy == Locking.FollowOn.DISALLOW ) {
				throw new IllegalQueryOperationException( "Locking with OFFSET/FETCH is not supported" );
			}
			else if ( followOnStrategy == Locking.FollowOn.IGNORE ) {
				strategy = LockStrategy.NONE;
			}
			else {
				strategy = LockStrategy.FOLLOW_ON;
			}
		}

		return strategy;
	}

	private boolean hasSetOperations(QuerySpec querySpec) {
		return querySpec.getFromClause().queryTableGroups( group -> group instanceof UnionTableGroup ? group : null ) != null;
	}

	@Override
	protected boolean shouldEmulateLateralWithIntersect(QueryPart queryPart) {
		// On Oracle 11 where there is no lateral support,
		// make sure we don't use intersect if the query has an offset/fetch clause
		return !queryPart.hasOffsetOrFetchClause();
	}

	@Override
	protected PaginationRenderingSupport getPaginationRenderingSupport() {
		return PaginationRenderingSupport.withValidation( paginationPlanSelection(), this::validatePaginationRequest );
	}

	private void validatePaginationRequest(PaginationRenderingRequest request) {
		if ( !isRowNumberingCurrentQueryPart() && !supportsOffsetFetchClause() ) {
			assertRowsOnlyFetchClauseType( request.queryPart() );
		}
	}

	private PaginationRenderingSupport paginationPlanSelection() {
		return request -> {
			final QueryPart queryPart = request.queryPart();
			if ( supportsOffsetFetchClause()
					&& request.isNestedInQueryGroup()
					&& queryPart.hasSortSpecifications()
					&& ( queryPart.isRoot() && !request.usesQueryOptionsLimit()
							|| !queryPart.hasOffsetOrFetchClause() ) ) {
				// If the query part has a query group parent, no offset/fetch clause, but an order by clause,
				// then we must render "offset 0 rows" as that is needed for the SQL to be valid
				return new PaginationRenderingPlan.ZeroOffset();
			}
			if ( !request.hasOffset() && !request.hasFetch() ) {
				return new PaginationRenderingPlan.OffsetFetch( true );
			}
			if ( getDialect().getVersion().getDatabaseMajorVersion() == 21
					&& request.queryPart() instanceof QueryGroup queryGroup && !queryGroup.isRoot() ) {
				// OFFSET/FETCH on a nested query group can crash Oracle 21c (ORA-03113).
				return new PaginationRenderingPlan.Window( true );
			}
			if ( !supportsOffsetFetchClause()
					// Work around an Oracle segmentation fault for insert queries with a plain query group and fetch clause.
					|| request.queryPart() instanceof QueryGroup
							&& getCurrentClause() == null
							&& getStatement() instanceof InsertSelectStatement ) {
				return new PaginationRenderingPlan.Window( true );
			}
			return new PaginationRenderingPlan.OffsetFetch( true );
		};
	}

	@Override
	protected DerivedTableRenderingSupport getDerivedTableRenderingSupport() {
		return StandardDerivedTableRenderingSupport.ORACLE;
	}

	@Override
	protected SetReturningFunctionRenderingSupport getSetReturningFunctionRenderingSupport() {
		return StandardSetReturningFunctionRenderingSupport.ORACLE;
	}

	@Override
	protected void renderQuerySpec(QuerySpec querySpec) {
		final LockOptions lockOptions = getLockOptions();
		final Locking.FollowOn followOnStrategy = lockOptions == null
				? Locking.FollowOn.ALLOW
				: lockOptions.getFollowOnStrategy();
		final EntityIdentifierMapping identifierMappingForLockingWrapper = identifierMappingForLockingWrapper( querySpec, followOnStrategy );
		final Expression offsetExpression;
		final Expression fetchExpression;
		final FetchClauseType fetchClauseType;
		if ( querySpec.isRoot() && hasLimit() ) {
			offsetExpression = getOffsetParameter();
			fetchExpression = getLimitParameter();
			fetchClauseType = FetchClauseType.ROWS_ONLY;
		}
		else {
			offsetExpression = querySpec.getOffsetClauseExpression();
			fetchExpression = querySpec.getFetchClauseExpression();
			fetchClauseType = querySpec.getFetchClauseType();
		}
		if ( identifierMappingForLockingWrapper == null ) {
			super.renderQuerySpec( querySpec );
		}
		else {
			super.renderQuerySpec(
					createLockingWrapper(
							querySpec,
							offsetExpression,
							fetchExpression,
							fetchClauseType,
							identifierMappingForLockingWrapper
					)
			);
			// the locking wrapper is the locking target, so its rendering includes the locking clause
		}
	}

	private QuerySpec createLockingWrapper(
			QuerySpec querySpec,
			Expression offsetExpression,
			Expression fetchExpression,
			FetchClauseType fetchClauseType,
			EntityIdentifierMapping identifierMappingForLockingWrapper) {

		final TableGroup rootTableGroup = querySpec.getFromClause().getRoots().get( 0 );
		final List<ColumnReference> idColumnReferences = new ArrayList<>( identifierMappingForLockingWrapper.getJdbcTypeCount() );
		identifierMappingForLockingWrapper.forEachSelectable(
				0,
				(selectionIndex, selectableMapping) -> {
					idColumnReferences.add( new ColumnReference( rootTableGroup.getPrimaryTableReference(), selectableMapping ) );
				}
		);
		final Expression idExpression;
		if ( identifierMappingForLockingWrapper instanceof EmbeddableValuedModelPart ) {
			idExpression = new SqlTuple( idColumnReferences, identifierMappingForLockingWrapper );
		}
		else {
			idExpression = idColumnReferences.get( 0 );
		}
		final QuerySpec subquery = new QuerySpec( false, 1 );
		for ( ColumnReference idColumnReference : idColumnReferences ) {
			subquery.getSelectClause().addSqlSelection( new SqlSelectionImpl( idColumnReference ) );
		}
		subquery.getFromClause().addRoot( rootTableGroup );
		subquery.applyPredicate( querySpec.getWhereClauseRestrictions() );
		if ( querySpec.hasSortSpecifications() ) {
			for ( SortSpecification sortSpecification : querySpec.getSortSpecifications() ) {
				subquery.addSortSpecification( sortSpecification );
			}
		}
		subquery.setOffsetClauseExpression( offsetExpression );
		subquery.setFetchClauseExpression( fetchExpression, fetchClauseType );

		// Mark the query spec as non-root even if it might be the root, to avoid applying the pagination there
		final QuerySpec lockingWrapper = new QuerySpec( false, 1 );
		setLockingTarget( lockingWrapper );
		lockingWrapper.getFromClause().addRoot( rootTableGroup );
		for ( SqlSelection sqlSelection : querySpec.getSelectClause().getSqlSelections() ) {
			lockingWrapper.getSelectClause().addSqlSelection( sqlSelection );
		}
		lockingWrapper.applyPredicate( new InSubQueryPredicate( idExpression, subquery, false ) );
		if ( querySpec.hasSortSpecifications() ) {
			for ( SortSpecification sortSpecification : querySpec.getSortSpecifications() ) {
				lockingWrapper.addSortSpecification( sortSpecification );
			}
		}
		return lockingWrapper;
	}

	private EntityIdentifierMapping identifierMappingForLockingWrapper(QuerySpec querySpec, Locking.FollowOn followOnStrategy) {
		// We only need a locking wrapper for very simple queries
		if ( canApplyLockingWrapper( querySpec )
				// There must be the need for locking in this query
				&& needsLocking()
				// The query uses some sort of pagination which makes the wrapper necessary
				&& needsLockingWrapper( querySpec, followOnStrategy )
				// The query may not have a group by, having and distinct clause, or use aggregate functions,
				// as these features will force the use of follow-on locking
				&& querySpec.getGroupByClauseExpressions().isEmpty()
				&& querySpec.getHavingClauseRestrictions() == null
				&& !querySpec.getSelectClause().isDistinct()
				&& !hasAggregateFunctions( querySpec ) ) {
			return ( (EntityMappingType) querySpec.getFromClause().getRoots().get( 0 ).getModelPart() ).getIdentifierMapping();
		}
		return null;
	}

	private boolean canApplyLockingWrapper(QuerySpec querySpec) {
		final FromClause fromClause;
		return querySpec.isRoot()
				// Must have a single root with no joins for an entity type
				&& ( fromClause = querySpec.getFromClause() ).getRoots().size() == 1
				&& !fromClause.hasJoins()
				&& fromClause.getRoots().get( 0 ).getModelPart() instanceof EntityMappingType;
	}

	private boolean needsLockingWrapper(QuerySpec querySpec, Locking.FollowOn followOnStrategy) {
		if ( followOnStrategy == Locking.FollowOn.FORCE ) {
			// user explicitly asked for follow-on locking
			return false;
		}

		return querySpec.getFetchClauseType() != FetchClauseType.ROWS_ONLY
				|| hasOffset( querySpec )
				|| hasLimit( querySpec );
	}

	@Override
	protected void renderRowNumber(SelectClause selectClause, QueryPart queryPart) {
		if ( !queryPart.hasSortSpecifications() ) {
			// Oracle doesn't allow an empty over clause for the row_number() function
			// For regular window function usage, we render a constant order by,
			// but since this is used for emulating limit/offset anyway, this is fine
			appendSql( "rownum" );
		}
		else {
			super.renderRowNumber( selectClause, queryPart );
		}
	}

	@Override
	protected void renderOver(Over<?> over) {
		final Expression expression = over.getExpression();
		if ( expression instanceof FunctionExpression functionExpression
				&& "row_number".equals( functionExpression.getFunctionName() ) ) {
			if ( over.getPartitions().isEmpty() && over.getOrderList().isEmpty()
					&& over.getStartKind() == FrameKind.UNBOUNDED_PRECEDING
					&& over.getEndKind() == FrameKind.CURRENT_ROW
					&& over.getExclusion() == FrameExclusion.NO_OTHERS ) {
				// Oracle doesn't allow an empty over clause for the row_number() function,
				// so we order by a constant
				append( "row_number() over(order by 1)" );
				return;
			}
		}
		super.renderOver( over );
	}

	@Override
	protected void renderComparison(Expression lhs, ComparisonOperator operator, Expression rhs) {
		if ( ( isJsonExpression( lhs ) || isJsonExpression( rhs ) )
				&& ( operator == ComparisonOperator.EQUAL || operator == ComparisonOperator.NOT_EQUAL
						|| operator == ComparisonOperator.DISTINCT_FROM
						|| operator == ComparisonOperator.NOT_DISTINCT_FROM ) ) {
			renderJsonComparison( lhs, operator, rhs );
			return;
		}
		final JdbcMappingContainer lhsExpressionType = lhs.getExpressionType();
		if ( lhsExpressionType == null || lhsExpressionType.getJdbcTypeCount() != 1 ) {
			renderComparisonEmulateDecode( lhs, operator, rhs );
			return;
		}
		final JdbcType jdbcType = lhsExpressionType.getSingleJdbcMapping().getJdbcType();
		switch ( jdbcType.getDdlTypeCode() ) {
			case SqlTypes.SQLXML:
				// In Oracle, XMLTYPE is not "comparable", so we have to use the xmldiff function for this purpose
				switch ( operator ) {
					case EQUAL:
					case NOT_DISTINCT_FROM:
						appendSql( "0=" );
						break;
					case NOT_EQUAL:
					case DISTINCT_FROM:
						appendSql( "1=" );
						break;
					default:
						renderComparisonEmulateDecode( lhs, operator, rhs );
						return;
				}
				appendSql( "existsnode(xmldiff(" );
				lhs.accept( this );
				appendSql( ',' );
				rhs.accept( this );
				appendSql( "),'/*[local-name()=''xdiff'']/*')" );
				break;
			case SqlTypes.VARCHAR:
			case SqlTypes.NVARCHAR:
			case SqlTypes.LONG32VARCHAR:
			case SqlTypes.LONG32NVARCHAR:
			case SqlTypes.VARBINARY:
			case SqlTypes.LONG32VARBINARY:
				// Some mappings can also turn into LOBs if the size is big enough
				if ( !(lhsExpressionType instanceof SqlTypedMapping sqlTypedMapping) || !sqlTypedMapping.isLob() ) {
					renderComparisonEmulateDecode( lhs, operator, rhs );
					break;
				}
				// Fall-through intended
			case SqlTypes.CLOB:
			case SqlTypes.NCLOB:
			case SqlTypes.BLOB:
				// In Oracle, BLOB, CLOB and NCLOB types are not "comparable",
				// so we have to use the dbms_lob.compare function for this purpose
				switch ( operator ) {
					case EQUAL:
						appendSql( "0=" );
						break;
					case NOT_EQUAL:
						appendSql( "0<>" );
						break;
					case NOT_DISTINCT_FROM:
						appendSql( "0=coalesce(" );
						break;
					case DISTINCT_FROM:
						appendSql( "0<>coalesce(" );
						break;
					default:
						renderComparisonEmulateDecode( lhs, operator, rhs );
						return;
				}
				appendSql( "dbms_lob.compare(" );
				lhs.accept( this );
				appendSql( ',' );
				rhs.accept( this );
				appendSql( ')' );
				switch ( operator ) {
					case NOT_DISTINCT_FROM:
					case DISTINCT_FROM:
						appendSql( ",case when " );
						lhs.accept( this );
						appendSql( " is null and " );
						rhs.accept( this );
						appendSql( " is null then 0 end)" );
						break;
				}
				break;
			case SqlTypes.ARRAY:
				final String arrayTypeName = ( (OracleArrayJdbcType) jdbcType ).getSqlTypeName();
				switch ( operator ) {
					case DISTINCT_FROM:
					case NOT_DISTINCT_FROM:
						appendSql( arrayTypeName );
						appendSql( "_distinct(" );
						renderSqlSelectExpression( lhs );
						appendSql( ',' );
						renderSqlSelectExpression( rhs );
						appendSql( ")" );
						break;
					default:
						appendSql( arrayTypeName );
						appendSql( "_cmp(" );
						renderSqlSelectExpression( lhs );
						appendSql( ',' );
						renderSqlSelectExpression( rhs );
						appendSql( ")" );
						break;
				}
				switch ( operator ) {
					case DISTINCT_FROM:
						appendSql( "=1" );
						break;
					case NOT_DISTINCT_FROM:
						appendSql( "=0" );
						break;
					case EQUAL:
						appendSql( "=0" );
						break;
					case NOT_EQUAL:
						appendSql( "<>0" );
						break;
					case LESS_THAN:
						appendSql( "=-1" );
						break;
					case GREATER_THAN:
						appendSql( "=1" );
						break;
					case LESS_THAN_OR_EQUAL:
						appendSql( "<=0" );
						break;
					case GREATER_THAN_OR_EQUAL:
						appendSql( ">=0" );
						break;
				}
				break;
			default:
				renderComparisonEmulateDecode( lhs, operator, rhs );
				break;
		}
	}

	private static boolean isJsonExpression(Expression expression) {
		final var type = expression.getExpressionType();
		return type != null && type.getJdbcTypeCount() == 1
				&& type.getSingleJdbcMapping().getJdbcType().isJson();
	}

	private static boolean isLobComparisonType(JdbcMappingContainer expressionType) {
		if ( expressionType == null || expressionType.getJdbcTypeCount() != 1 ) {
			return false;
		}
		return switch ( expressionType.getSingleJdbcMapping().getJdbcType().getDdlTypeCode() ) {
			case SqlTypes.CLOB, SqlTypes.NCLOB, SqlTypes.BLOB -> true;
			// Some mappings can also turn into LOBs if the size is big enough
			case SqlTypes.VARCHAR,
					SqlTypes.NVARCHAR,
					SqlTypes.LONG32VARCHAR,
					SqlTypes.LONG32NVARCHAR,
					SqlTypes.VARBINARY,
					SqlTypes.LONG32VARBINARY -> expressionType instanceof SqlTypedMapping sqlTypedMapping
							&& sqlTypedMapping.isLob();
			default -> false;
		};
	}

	private void renderLobInListPredicate(Expression lhs, InListPredicate predicate) {
		// In Oracle, LOBs are not "comparable", so we have to compare with every list element separately
		final var operator = predicate.isNegated() ? ComparisonOperator.NOT_EQUAL : ComparisonOperator.EQUAL;
		final String junction = predicate.isNegated() ? " and " : " or ";
		appendSql( OPEN_PARENTHESIS );
		String separator = "";
		for ( var expression : predicate.getListExpressions() ) {
			appendSql( separator );
			renderComparison( lhs, operator, unwrapSingleElementTuple( expression ) );
			separator = junction;
		}
		appendSql( CLOSE_PARENTHESIS );
	}

	private static Expression unwrapSingleElementTuple(Expression expression) {
		final var tuple = SqlTupleContainer.getSqlTuple( expression );
		return tuple != null && tuple.getExpressions().size() == 1
				? tuple.getExpressions().get( 0 )
				: expression;
	}

	private void renderJsonComparison(Expression lhs, ComparisonOperator operator, Expression rhs) {
		final boolean nullSafe = operator == ComparisonOperator.DISTINCT_FROM
				|| operator == ComparisonOperator.NOT_DISTINCT_FROM;
		appendSql( "case when " );
		if ( nullSafe ) {
			lhs.accept( this );
			appendSql( " is null and " );
			rhs.accept( this );
			appendSql( " is null then 1 when " );
		}
		lhs.accept( this );
		appendSql( " is null or " );
		rhs.accept( this );
		appendSql( nullSafe ? " is null then 0 when json_equal(" : " is null then null when json_equal(" );
		renderJsonComparisonOperand( lhs );
		appendSql( ',' );
		renderJsonComparisonOperand( rhs );
		appendSql( " error on error) then 1 else 0 end=" );
		appendSql( operator == ComparisonOperator.EQUAL || operator == ComparisonOperator.NOT_DISTINCT_FROM
				? '1' : '0' );
	}

	private void renderJsonComparisonOperand(Expression expression) {
		if ( getDialect().getVersion().isSame( 21 ) ) {
			// Oracle 21c's JSON_EQUAL accepts top-level scalars only as native JSON.
			appendSql( "json(" );
			expression.accept( this );
			appendSql( CLOSE_PARENTHESIS );
		}
		else {
			expression.accept( this );
		}
	}

	@Override
	protected void renderInListPredicate(InListPredicate predicate) {
		final var lhs = unwrapSingleElementTuple( predicate.getTestExpression() );
		if ( predicate.getListExpressions().isEmpty() ) {
			super.renderInListPredicate( predicate );
			return;
		}
		if ( !isJsonExpression( lhs ) ) {
			if ( isLobComparisonType( lhs.getExpressionType() ) ) {
				renderLobInListPredicate( lhs, predicate );
			}
			else {
				super.renderInListPredicate( predicate );
			}
			return;
		}
		final var operator = predicate.isNegated() ? ComparisonOperator.NOT_EQUAL : ComparisonOperator.EQUAL;
		final String junction = predicate.isNegated() ? " and " : " or ";
		appendSql( OPEN_PARENTHESIS );
		String separator = "";
		for ( var expression : predicate.getListExpressions() ) {
			appendSql( separator );
			renderJsonComparison( lhs, operator, unwrapSingleElementTuple( expression ) );
			separator = junction;
		}
		appendSql( CLOSE_PARENTHESIS );
	}

	@Override
	protected void renderSelectTupleComparison(
			List<SqlSelection> lhsExpressions,
			SqlTuple tuple,
			ComparisonOperator operator) {
		if(getDialect().getVersion().isSameOrAfter(23)) {
			super.renderSelectTupleComparison(lhsExpressions, tuple, operator);
		}
		else {
			emulateSelectTupleComparison(lhsExpressions, tuple.getExpressions(), operator, true);
		}
	}

	@Override
	protected void renderPartitionItem(Expression expression) {
		if ( expression instanceof Literal ) {
			appendSql( "()" );
		}
		else if ( expression instanceof Summarization summarization ) {
			appendSql( summarization.getKind().sqlText() );
			appendSql( OPEN_PARENTHESIS );
			renderCommaSeparated( summarization.getGroupings() );
			appendSql( CLOSE_PARENTHESIS );
		}
		else {
			expression.accept( this );
		}
	}

	private boolean supportsOffsetFetchClause() {
		return getDialect().getFetchClauseSupport().supports( FetchClauseType.ROWS_ONLY );
	}

	@Override
	protected void renderNull(Literal literal) {
		if ( getParameterRenderingMode() == SqlAstNodeRenderingMode.NO_UNTYPED ) {
			switch ( literal.getJdbcMapping().getJdbcType().getDdlTypeCode() ) {
				case SqlTypes.BLOB:
					appendSql( "to_blob(null)" );
					break;
				case SqlTypes.CLOB:
					appendSql( "to_clob(null)" );
					break;
				case SqlTypes.NCLOB:
					appendSql( "to_nclob(null)" );
					break;
				default:
					super.renderNull( literal );
					break;
			}
		}
		else {
			super.renderNull( literal );
		}
	}

	@Override
	protected void renderCasted(Expression expression, CastTarget target) {
		final var jdbcType = target.getJdbcMapping().getJdbcType();
		// Oracle doesn't like casting to blob. The cast function handles the BLOB cast type,
		// but not other types which are stored as BLOB, like JSON.
		if ( jdbcType.getDdlTypeCode() == SqlTypes.BLOB && jdbcType.getCastType() != CastType.BLOB ) {
			appendSql( "to_blob(" );
			expression.accept( this );
			appendSql( CLOSE_PARENTHESIS );
		}
		else {
			super.renderCasted( expression, target );
		}
	}

	@Override
	protected void renderSetAssignment(Assignment assignment) {
		final List<ColumnReference> columnReferences = assignment.getAssignable().getColumnReferences();
		final Expression assignedValue = assignment.getAssignedValue();
		if ( columnReferences.size() == 1 ) {
			columnReferences.get( 0 ).appendColumnForWrite( this );
			appendSql( '=' );
			final SqlTuple sqlTuple = SqlTupleContainer.getSqlTuple( assignedValue );
			if ( sqlTuple != null ) {
				assert sqlTuple.getExpressions().size() == 1;
				renderAssignmentValue( assignment.getAssignable(), columnReferences.get( 0 ), sqlTuple.getExpressions().get( 0 ) );
			}
			else {
				renderAssignmentValue( assignment.getAssignable(), columnReferences.get( 0 ), assignedValue );
			}
		}
		else if ( assignedValue instanceof SelectStatement ) {
			char separator = OPEN_PARENTHESIS;
			for ( ColumnReference columnReference : columnReferences ) {
				appendSql( separator );
				columnReference.appendColumnForWrite( this );
				separator = COMMA_SEPARATOR_CHAR;
			}
			appendSql( ")=" );
			renderAssignmentValue( assignment.getAssignable(), null, assignedValue );
		}
		else if ( assignedValue instanceof SqlTupleContainer sqlTupleContainer ) {
			final List<? extends Expression> expressions =
					sqlTupleContainer.getSqlTuple().getExpressions();
			columnReferences.get( 0 ).appendColumnForWrite( this, null );
			appendSql( '=' );
			renderAssignmentValue( assignment.getAssignable(), columnReferences.get( 0 ), expressions.get( 0 ) );
			for ( int i = 1; i < columnReferences.size(); i++ ) {
				appendSql( ',' );
				columnReferences.get( i ).appendColumnForWrite( this, null );
				appendSql( '=' );
				renderAssignmentValue( assignment.getAssignable(), columnReferences.get( i ), expressions.get( i ) );
			}
		}
		else {
			throw new AssertionFailure( "Unexpected assigned value" );
		}
	}

	@Override
	protected void renderMergeMatched(OptionalTableUpdate optionalTableUpdate) {
		// Oracle's DELETE WHERE belongs to the update arm.
		renderMergeUpdate( optionalTableUpdate );
	}

	@Override
	protected void renderMergeTargetAlias() {
		appendSql( "t" );
	}

	@Override
	protected void renderMergeSourceAlias() {
		appendSql( "s" );
	}

	private static final String MERGE_ACTION = "hib_merge_action";

	@Override
	protected void renderMergeInsert(OptionalTableUpdate optionalTableUpdate) {
		appendSql( "when not matched then " );
		renderMergeInsertValues( optionalTableUpdate );
		if ( optionalTableUpdate.getMutatingTable().isOptional() ) {
			appendSql( " where " );
			renderMergeInsertCondition( optionalTableUpdate );
		}
	}

	@Override
	protected void renderMergeUsingQuery(OptionalTableUpdate optionalTableUpdate) {
		if ( optionalTableUpdate.getMutatingTable().isOptional()
				&& optionalTableUpdate.getValueBindings().stream().anyMatch( ColumnValueBinding::isAttributeUpdatable ) ) {
			appendSql( "select s.*,case when" );
			String separator = " ";
			for ( ColumnValueBinding valueBinding : optionalTableUpdate.getValueBindings() ) {
				if ( valueBinding.isAttributeUpdatable() ) {
					appendSql( separator );
					valueBinding.getColumnReference().appendColumnForWrite( this, "s" );
					appendSql( " is not null" );
					separator = " or ";
				}
			}
			appendSql( " then 1 else 0 end " );
			appendSql( MERGE_ACTION );
			appendSql( " from (" );
			super.renderMergeUsingQuery( optionalTableUpdate );
			appendSql( ") s" );
		}
		else {
			super.renderMergeUsingQuery( optionalTableUpdate );
		}
	}

	@Override
	protected void renderMergeUpdate(OptionalTableUpdate optionalTableUpdate) {
		final List<ColumnValueBinding> valueBindings = optionalTableUpdate.getValueBindings();
		final List<ColumnValueBinding> optimisticLockBindings = optionalTableUpdate.getOptimisticLockBindings();

		if ( valueBindings.stream().anyMatch( ColumnValueBinding::isAttributeUpdatable ) ) {
			appendSql( "when matched then update set" );
			char separatorChar = ' ';
			for ( ColumnValueBinding binding : valueBindings ) {
				if ( binding.isAttributeUpdatable() ) {
					appendSql( separatorChar );
					binding.getColumnReference().appendColumnForWrite( this, null );
					appendSql( '=' );
					if ( optionalTableUpdate.getMutatingTable().isOptional() ) {
						appendSql( "case when s." );
						appendSql( MERGE_ACTION );
						appendSql( "=1" );
						renderUnassignedColumnChecks( optionalTableUpdate, false );
						appendSql( " then " );
						renderMergeUpdateValue( binding, "t", "s" );
						appendSql( " else " );
						binding.getColumnReference().appendColumnForWrite( this, "t" );
						appendSql( " end" );
					}
					else {
						renderMergeUpdateValue( binding, "t", "s" );
					}
					separatorChar = COMMA_SEPARATOR_CHAR;
				}
			}
			String separator = " where ";
			for ( ColumnValueBinding optimisticLockBinding : optimisticLockBindings ) {
				appendSql( separator );
				renderMergeRestriction( optimisticLockBinding );
				separator = " and ";
			}
			if ( optionalTableUpdate.getMutatingTable().isOptional() ) {
				// Oracle evaluates DELETE WHERE on the row after this update.
				renderMergeDelete( optionalTableUpdate );
			}
		}
	}

	@Override
	protected void renderMergeDelete(OptionalTableUpdate optionalTableUpdate) {
		appendSql( " delete where s." );
		appendSql( MERGE_ACTION );
		appendSql( "=0" );
		renderUnassignedColumnChecks( optionalTableUpdate, true );
	}
}
