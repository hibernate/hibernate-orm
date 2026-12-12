package org.hibernate.dialect.sql.ast.internal;

import org.hibernate.dialect.sql.ast.spi.PaginationRenderingPlan;
import org.hibernate.dialect.sql.ast.spi.PaginationRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.PostgreSQLFamilySqlAstTranslator;
import org.hibernate.dialect.sql.ast.spi.InsertConflictRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.StandardInsertConflictRenderingSupport;
import org.hibernate.query.common.FetchClauseType;
import org.hibernate.sql.ast.spi.Statement;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;
import org.hibernate.sql.ast.spi.query.cte.CteMaterialization;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.Literal;
import org.hibernate.sql.ast.spi.query.expression.SqlTuple;
import org.hibernate.sql.ast.spi.query.expression.Summarization;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.QueryPartTableReference;
import org.hibernate.sql.ast.spi.query.predicate.BooleanExpressionPredicate;
import org.hibernate.sql.ast.spi.query.predicate.InArrayPredicate;
import org.hibernate.sql.ast.spi.query.predicate.InListPredicate;
import org.hibernate.sql.ast.spi.query.predicate.InSubQueryPredicate;
import org.hibernate.sql.ast.spi.query.predicate.LikePredicate;
import org.hibernate.sql.ast.spi.query.update.UpdateStatement;
import org.hibernate.sql.exec.spi.JdbcOperation;
import org.hibernate.sql.ast.spi.model.OptionalTableInsert;
import org.hibernate.sql.ast.spi.model.TableInsertStandard;

/**
 * A SQL AST translator for Cockroach.
 *
 * @author Christian Beikov
 */
public class CockroachSqlAstTranslator<T extends JdbcOperation> extends PostgreSQLFamilySqlAstTranslator<T> {

	public CockroachSqlAstTranslator(SqlAstTranslationRequest<? extends Statement, T> request) {
		super( request );
	}

	@Override
	protected ColumnReference getUpdateTargetRowIdentifier() {
		final var statement = getCurrentDmlStatement();
		if ( statement.getMutationTarget() != null ) {
			final var key = statement.getMutationTarget().getIdentifierTableMapping().getKeyDetails();
			return new ColumnReference( statement.getTargetTable(), key.getKeyColumn( 0 ) );
		}
		// In a multi-table update, each table is restricted by its own key.
		if ( statement instanceof UpdateStatement update ) {
			final var restriction = update.getRestriction();
			if ( restriction instanceof InSubQueryPredicate in ) {
				return firstKeyColumn( in.getTestExpression() );
			}
			if ( restriction instanceof InListPredicate in ) {
				return firstKeyColumn( in.getTestExpression() );
			}
		}
		return null;
	}

	private static ColumnReference firstKeyColumn(Expression key) {
		return (key instanceof SqlTuple tuple ? tuple.getExpressions().get( 0 ) : key).getColumnReference();
	}

	@Override
	protected ColumnReference getInsertSourceRowIdentifier() {
		return new ColumnReference( "src_", "rn_", false, null, getIntegerType() );
	}

	@Override
	protected void renderTransformedInsertTable(QueryPartTableReference source) {
		// Correlate encryption with each result row, even for a constant projection.
		appendSql( "(select src_.*,row_number() over () rn_ from " );
		super.renderTransformedInsertTable( source );
		appendSql( ") src_" );
	}

	@Override
	protected void renderInsertIntoNoColumns(TableInsertStandard tableInsert) {
		renderIntoIntoAndTable( tableInsert );
		appendSql( "default values" );
	}

	@Override
	protected void renderStandardTableInsert(TableInsertStandard tableInsert) {
		renderInsertInto( tableInsert );
		if ( tableInsert instanceof OptionalTableInsert optionalTableInsert ) {
			appendSql( " on conflict " );
			final String constraintName = optionalTableInsert.getConstraintName();
			if ( constraintName != null ) {
				appendSql( " on constraint " );
				appendSql( constraintName );
			}
			else {
				char separator = '(';
				for ( String constraintColumnName : optionalTableInsert.getConstraintColumnNames() ) {
					appendSql( separator );
					appendSql( constraintColumnName );
					separator = ',';
				}
				appendSql( ')' );
			}
			appendSql( " do nothing" );
		}
	}

	@Override
	protected InsertConflictRenderingSupport getInsertConflictRenderingSupport() {
		return StandardInsertConflictRenderingSupport.STANDARD;
	}

	@Override
	protected void renderDmlTargetTableExpression(NamedTableReference tableReference) {
		super.renderDmlTargetTableExpression( tableReference );
		final Statement currentStatement = getCurrentStatement();
		if ( !( currentStatement instanceof UpdateStatement updateStatement )
				|| !hasNonTrivialFromClause( updateStatement.getFromClause() ) ) {
			// For UPDATE statements we render a full FROM clause and a join condition to match target table rows,
			// but for that to work, we have to omit the alias for the target table reference here
			renderTableReferenceIdentificationVariable( tableReference );
		}
	}

	@Override
	protected void renderFromClauseAfterUpdateSet(UpdateStatement statement) {
		renderFromClauseJoiningDmlTargetReference( statement );
	}

	@Override
	protected void renderExpressionAsClauseItem(Expression expression) {
		expression.accept( this );
	}

	@Override
	protected void renderBooleanExpressionPredicate(BooleanExpressionPredicate booleanExpressionPredicate) {
		if ( booleanExpressionPredicate.isNegated() ) {
			super.renderBooleanExpressionPredicate( booleanExpressionPredicate );
		}
		else {
			final boolean isNegated = booleanExpressionPredicate.isNegated();
			if ( isNegated ) {
				appendSql( "not (" );
			}
			booleanExpressionPredicate.getExpression().accept( this );
			if ( isNegated ) {
				appendSql( CLOSE_PARENTHESIS );
			}
		}
	}

	@Override
	protected void renderMaterializationHint(CteMaterialization materialization) {
		if ( materialization == CteMaterialization.NOT_MATERIALIZED ) {
			appendSql( "not " );
		}
		appendSql( "materialized " );
	}

	@Override
	protected PaginationRenderingSupport getPaginationRenderingSupport() {
		return request -> request.fetchClauseType() != null
				&& request.fetchClauseType() != FetchClauseType.ROWS_ONLY
				? new PaginationRenderingPlan.Window( true )
				: new PaginationRenderingPlan.LimitOffset();
	}

	@Override
	protected void renderPartitionItem(Expression expression) {
		if ( expression instanceof Literal ) {
			appendSql( "'0' || '0'" );
		}
		else if ( expression instanceof Summarization ) {
			// This could theoretically be emulated by rendering all grouping variations of the query and
			// connect them via union all but that's probably pretty inefficient and would have to happen
			// on the query spec level
			throw new UnsupportedOperationException( "Summarization is not supported by DBMS" );
		}
		else {
			expression.accept( this );
		}
	}

	@Override
	protected void renderLikePredicateExpression(LikePredicate likePredicate) {
		// Custom implementation because CockroachDB uses backslash as default escape character
		likePredicate.getMatchExpression().accept( this );
		if ( likePredicate.isNegated() ) {
			appendSql( " not" );
		}
		if ( likePredicate.isCaseSensitive() ) {
			appendSql( " like " );
		}
		else {
			appendSql( WHITESPACE );
			appendSql( getDialect().getPredicateSupport().getCaseInsensitiveLikeOperator().orElseThrow() );
			appendSql( WHITESPACE );
		}
		likePredicate.getPattern().accept( this );
		if ( likePredicate.getEscapeCharacter() != null ) {
			appendSql( " escape " );
			likePredicate.getEscapeCharacter().accept( this );
		}
		else {
			appendSql( " escape ''" );
		}
	}

	@Override
	protected void renderInArrayPredicate(InArrayPredicate inArrayPredicate) {
		inArrayPredicate.getTestExpression().accept( this );
		appendSql( " = any(" );
		inArrayPredicate.getArrayParameter().accept( this );
		appendSql( ')' );
	}
}
