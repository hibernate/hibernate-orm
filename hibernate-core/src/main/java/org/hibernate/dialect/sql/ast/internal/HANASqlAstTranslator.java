package org.hibernate.dialect.sql.ast.internal;

import java.util.ArrayList;
import java.util.List;

import jakarta.annotation.Nullable;

import org.hibernate.MappingException;
import org.hibernate.dialect.HANADialect;
import org.hibernate.dialect.function.array.DdlTypeHelper;
import org.hibernate.dialect.sql.ast.spi.DerivedTableRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.InsertConflictRenderingPlan;
import org.hibernate.dialect.sql.ast.spi.InsertConflictRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.PaginationRenderingPlan;
import org.hibernate.dialect.sql.ast.spi.PaginationRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.QueryMutationRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.StandardQueryMutationRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.StandardDerivedTableRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.StandardInsertConflictRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.SetReturningFunctionRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.StandardSetReturningFunctionRenderingSupport;
import org.hibernate.query.common.FetchClauseType;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.sql.ast.spi.translation.Clause;
import org.hibernate.sql.ast.spi.translation.SqlAstNodeRenderingMode;
import org.hibernate.dialect.sql.ast.spi.AbstractSqlAstTranslator;
import org.hibernate.sql.ast.spi.Statement;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.Literal;
import org.hibernate.sql.ast.spi.query.expression.SqlTypedExpression;
import org.hibernate.sql.ast.spi.query.expression.Summarization;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.ast.spi.query.predicate.InListPredicate;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.update.UpdateStatement;
import org.hibernate.sql.exec.spi.JdbcOperation;
import org.hibernate.sql.ast.spi.model.TableInsertStandard;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.jdbc.JdbcType;

import static org.hibernate.sql.ast.spi.query.expression.SqlTupleContainer.getSqlTuple;

/**
 * An SQL AST translator for HANA.
 *
 * @author Christian Beikov
 */
public class HANASqlAstTranslator<T extends JdbcOperation> extends AbstractSqlAstTranslator<T> {

	private @Nullable List<String> cursorParameterTypes;

	public HANASqlAstTranslator(SqlAstTranslationRequest<? extends Statement, T> request) {
		super( request );
	}

	private boolean isHanaCloud() {
		return ( (HANADialect) getDialect() ).isCloud();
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

		// FOR UPDATE belongs to a top-level SELECT. An anonymous SQLScript
		// block can consume its cursor and return the count in the same call.
		appendSql( "begin declare cursor matching_ for " );
		final var inputs = new ArrayList<String>();
		cursorParameterTypes = inputs;
		try {
			renderCursorQuery( statement.getSourceSelectStatement().getFirstQuerySpec() );
			renderStatementPrefix( sql -> {
				sql.appendSql( "do (" );
				for ( int i = 0; i < inputs.size(); i++ ) {
					sql.appendSql( "in p" + ( i + 1 ) + " " + inputs.get( i ) + " => ?," );
				}
				sql.appendSql( "out n_ integer => ?) " );
			} );
		}
		finally {
			cursorParameterTypes = null;
		}
		appendSql( "; n_ = 0; for r_ as matching_ do " );
		renderCursorInsert( statement, ":r_" );
		appendSql( "; n_ = :n_ + 1; end for; end;" );
	}

	@Override
	protected String createParameterMarker(int position, JdbcType jdbcType, Expression parameter) {
		if ( cursorParameterTypes == null ) {
			return super.createParameterMarker( position, jdbcType, parameter );
		}
		final var types = getSessionFactory().getTypeConfiguration();
		cursorParameterTypes.add( parameter instanceof SqlTypedExpression typed
				? DdlTypeHelper.getCastTypeName( typed.getSqlTypedMapping(), types )
				: DdlTypeHelper.getCastTypeName( parameter.getExpressionType(), types ) );
		return ":p" + position;
	}

	@Override
	protected InsertConflictRenderingSupport getInsertConflictRenderingSupport() {
		return StandardInsertConflictRenderingSupport.MERGE;
	}

	@Override
	protected QueryMutationRenderingSupport getQueryMutationRenderingSupport() {
		return isHanaCloud()
				? StandardQueryMutationRenderingSupport.MERGE
				: StandardQueryMutationRenderingSupport.STANDARD;
	}

	@Override
	protected void renderUpdateClause(UpdateStatement updateStatement) {
		// HANA Cloud does not support the FROM clause in UPDATE statements
		if ( isHanaCloud() ) {
			super.renderUpdateClause( updateStatement );
		}
		else {
			appendSql( "update" );
			renderTableReferenceIdentificationVariable( updateStatement.getTargetTable() );
		}
	}

	@Override
	protected void renderFromClauseAfterUpdateSet(UpdateStatement statement) {
		// HANA Cloud does not support the FROM clause in UPDATE statements
		if ( !isHanaCloud() ) {
			if ( statement.getFromClause().getRoots().isEmpty() ) {
				appendSql( " from " );
				renderDmlTargetTableExpression( statement.getTargetTable() );
			}
			else {
				visitFromClause( statement.getFromClause() );
			}
		}
	}

	@Override
	protected void renderDmlTargetTableExpression(NamedTableReference tableReference) {
		super.renderDmlTargetTableExpression( tableReference );
		if ( getCurrentClause() != Clause.INSERT ) {
			renderTableReferenceIdentificationVariable( tableReference );
		}
	}

	@Override
	protected PaginationRenderingSupport getPaginationRenderingSupport() {
		return request -> request.fetchClauseType() != null
				&& request.fetchClauseType() != FetchClauseType.ROWS_ONLY
				? new PaginationRenderingPlan.Window( true )
				: new PaginationRenderingPlan.LimitOffset();
	}

	@Override
	protected DerivedTableRenderingSupport getDerivedTableRenderingSupport() {
		return StandardDerivedTableRenderingSupport.HANA;
	}

	@Override
	protected SetReturningFunctionRenderingSupport getSetReturningFunctionRenderingSupport() {
		return StandardSetReturningFunctionRenderingSupport.HANA;
	}

	/**
	 * Renders the pattern of a like predicate that emulates the equality comparison of LOB values,
	 * escaping all characters that have a special meaning in a pattern.
	 */
	private void renderLikeEqualityPattern(Expression pattern) {
		renderEscapedLikeEqualityPattern( pattern, "replace", "%_" );
	}

	@Override
	protected void renderComparison(Expression lhs, ComparisonOperator operator, Expression rhs) {
		// In SAP HANA, LOBs are not "comparable", so we have to use a like predicate for comparison
		final boolean isLob = isLob( lhs.getExpressionType() );
		if ( isLob && isLikeEqualityOperandSwapNeeded( lhs, operator, rhs ) ) {
			renderComparison( rhs, operator, lhs );
			return;
		}
		if ( operator == ComparisonOperator.DISTINCT_FROM || operator == ComparisonOperator.NOT_DISTINCT_FROM ) {
			if ( isLob ) {
				switch ( operator ) {
					case DISTINCT_FROM:
						appendSql( "case when " );
						lhs.accept( this );
						appendSql( " like " );
						renderLikeEqualityPattern( rhs );
						appendSql( " or " );
						lhs.accept( this );
						appendSql( " is null and " );
						rhs.accept( this );
						appendSql( " is null then 0 else 1 end=1" );
						return;
					case NOT_DISTINCT_FROM:
						appendSql( "case when " );
						lhs.accept( this );
						appendSql( " like " );
						renderLikeEqualityPattern( rhs );
						appendSql( " or " );
						lhs.accept( this );
						appendSql( " is null and " );
						rhs.accept( this );
						appendSql( " is null then 0 else 1 end=0" );
						return;
					default:
						// Fall through
						break;
				}
			}
			// HANA does not support plain parameters in the select clause of the intersect emulation
			withParameterRenderingMode(
					SqlAstNodeRenderingMode.NO_PLAIN_PARAMETER,
					() -> renderComparisonEmulateIntersect( lhs, operator, rhs )
			);
		}
		else {
			if ( isLob ) {
				switch ( operator ) {
					case EQUAL:
						lhs.accept( this );
						appendSql( " like " );
						renderLikeEqualityPattern( rhs );
						return;
					case NOT_EQUAL:
						lhs.accept( this );
						appendSql( " not like " );
						renderLikeEqualityPattern( rhs );
						return;
					default:
						// Fall through
						break;
				}
			}
			renderComparisonStandard( lhs, operator, rhs );
		}
	}

	@Override
	protected void renderInListPredicate(InListPredicate inListPredicate) {
		final var testExpression = unwrapSingleElementTuple( inListPredicate.getTestExpression() );
		final var listExpressions = inListPredicate.getListExpressions();
		if ( listExpressions.isEmpty() || !isLob( testExpression.getExpressionType() ) ) {
			super.renderInListPredicate( inListPredicate );
		}
		else {
			// In SAP HANA, LOBs are not "comparable", so we have to compare with every list element separately
			final boolean negated = inListPredicate.isNegated();
			String separator = "";
			appendSql( '(' );
			for ( var listExpression : listExpressions ) {
				appendSql( separator );
				renderComparison(
						testExpression,
						negated ? ComparisonOperator.NOT_EQUAL : ComparisonOperator.EQUAL,
						unwrapSingleElementTuple( listExpression )
				);
				separator = negated ? " and " : " or ";
			}
			appendSql( ')' );
		}
	}

	private static Expression unwrapSingleElementTuple(Expression expression) {
		final var tuple = getSqlTuple( expression );
		return tuple != null && tuple.getExpressions().size() == 1
				? tuple.getExpressions().get( 0 )
				: expression;
	}

	@Override
	protected void renderSelectExpression(Expression expression) {
		if ( isPlainBinaryParameter( expression ) ) {
			// HANA assumes that a plain parameter in the select clause is a string,
			// and then fails to convert the bytes bound to it from hexadecimal format
			renderCasted( expression );
		}
		else {
			super.renderSelectExpression( expression );
		}
	}

	private boolean isPlainBinaryParameter(Expression expression) {
		if ( getParameterRenderingMode() == SqlAstNodeRenderingMode.DEFAULT && isParameter( expression ) ) {
			final var expressionType = expression.getExpressionType();
			return expressionType != null
				&& expressionType.getJdbcTypeCount() == 1
				&& switch ( expressionType.getSingleJdbcMapping().getJdbcType().getDdlTypeCode() ) {
					case SqlTypes.BINARY, SqlTypes.VARBINARY -> true;
					default -> false;
				};
		}
		else {
			return false;
		}
	}

	@Override
	protected void renderPartitionItem(Expression expression) {
		if ( expression instanceof Literal ) {
			appendSql( "grouping sets (())" );
		}
		else if ( expression instanceof Summarization ) {
			throw new UnsupportedOperationException( "Summarization is not supported by DBMS" );
		}
		else {
			expression.accept( this );
		}
	}

	@Override
	protected void renderInsertIntoNoColumns(TableInsertStandard tableInsert) {
		throw new MappingException(
				String.format(
						"The INSERT statement for table [%s] contains no column, and this is not supported by [%s]",
						tableInsert.getMutatingTable().getTableId(),
						getDialect()
				)
		);
	}

}
