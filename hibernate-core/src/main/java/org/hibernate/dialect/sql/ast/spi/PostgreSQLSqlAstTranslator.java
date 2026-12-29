package org.hibernate.dialect.sql.ast.spi;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.SPI;
import org.hibernate.metamodel.mapping.JdbcMappingContainer;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.query.common.FetchClauseType;
import org.hibernate.sql.ast.spi.Statement;
import org.hibernate.sql.ast.spi.query.cte.CteMaterialization;
import org.hibernate.sql.ast.spi.query.cte.CteStatement;
import org.hibernate.sql.ast.spi.query.expression.Any;
import org.hibernate.sql.ast.spi.query.expression.Every;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.query.expression.Literal;
import org.hibernate.sql.ast.spi.query.expression.Summarization;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.predicate.InArrayPredicate;
import org.hibernate.sql.ast.spi.query.predicate.LikePredicate;
import org.hibernate.sql.ast.spi.query.predicate.NullnessPredicate;
import org.hibernate.sql.ast.spi.query.update.UpdateStatement;
import org.hibernate.sql.exec.spi.JdbcOperation;
import org.hibernate.sql.ast.spi.model.OptionalTableInsert;
import org.hibernate.sql.ast.spi.model.TableInsertStandard;
import org.hibernate.type.SqlTypes;

/**
 * A SQL AST translator for PostgreSQL.
 *
 * @author Christian Beikov
 */
@SPI({ SPI.Role.USE, SPI.Role.IMPLEMENT })
public class PostgreSQLSqlAstTranslator<T extends JdbcOperation> extends PostgreSQLFamilySqlAstTranslator<T> {

	@SPI(SPI.Role.IMPLEMENT)
	public PostgreSQLSqlAstTranslator(SqlAstTranslationRequest<? extends Statement, T> request) {
		super( request );
	}

	@Override
	@SPI({ SPI.Role.IMPLEMENT, SPI.Role.SUPPLY })
	protected SelectItemReferenceStrategy getGroupBySelectItemReferenceStrategy() {
		return SelectItemReferenceStrategy.POSITION;
	}

	@Override
	protected void renderInArrayPredicate(InArrayPredicate inArrayPredicate) {
		inArrayPredicate.getTestExpression().accept( this );
		appendSql( " = any (" );
		inArrayPredicate.getArrayParameter().accept( this );
		appendSql( ")" );
	}

	@Override
	protected String getArrayContainsFunction() {
		return super.getArrayContainsFunction();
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
	protected void renderInsertIntoNoColumns(TableInsertStandard tableInsert) {
		renderIntoIntoAndTable( tableInsert );
		appendSql( "default values" );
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
				|| !hasNonTrivialFromClause( updateStatement.getFromClause() )
				|| hasIndependentFromClause( updateStatement ) ) {
			// Only omit the alias when the target is repeated in the FROM clause.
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
	protected void renderComparison(Expression lhs, ComparisonOperator operator, Expression rhs) {
		final var cast = comparisonCast( lhs, operator, rhs );
		if ( cast == null ) {
			renderComparisonStandard( lhs, operator, rhs );
		}
		else {
			renderCast( lhs, cast );
			appendSql( operator.sqlText() );
			renderCast( rhs, cast );
		}
	}

	@Nullable
	private static String comparisonCast(
			@Nonnull Expression lhs,
			@Nonnull ComparisonOperator operator,
			@Nonnull Expression rhs
	) {
		// ANY and ALL must immediately follow the comparison operator.
		if ( rhs instanceof Any || rhs instanceof Every ) {
			return null;
		}
		final var type = lhs.getExpressionType();
		if ( type == null || type.getJdbcTypeCount() != 1 ) {
			return null;
		}
		// PostgreSQL has no equality operator for xml or json. A json column
		// may be compared with a JDBC parameter bound as jsonb.
		return switch ( operator ) {
			case EQUAL, NOT_EQUAL, DISTINCT_FROM, NOT_DISTINCT_FROM ->
					switch ( type.getSingleJdbcMapping().getJdbcType().getDdlTypeCode() ) {
						case SqlTypes.SQLXML -> "text";
						case SqlTypes.JSON -> "jsonb";
						default -> null;
					};
			default -> null;
		};
	}

	private void renderCast(@Nonnull Expression expression, @Nonnull String type) {
		appendSql( "cast(" );
		expression.accept( this );
		appendSql( " as " );
		appendSql( type );
		appendSql( ')' );
	}

	@Override
	protected void renderNullnessPredicate(NullnessPredicate nullnessPredicate) {
		final Expression expression = nullnessPredicate.getExpression();
		final JdbcMappingContainer expressionType = expression.getExpressionType();
		if ( isStruct( expressionType ) ) {
			// Surprise, the null predicate checks if all components of the struct are null or not,
			// rather than the column itself, so we have to use the distinct from predicate to implement this instead
			expression.accept( this );
			if ( nullnessPredicate.isNegated() ) {
				appendSql( " is distinct from null" );
			}
			else {
				appendSql( " is not distinct from null" );
			}
		}
		else {
			super.renderNullnessPredicate( nullnessPredicate );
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
				&& !getDialect().getFetchClauseSupport().supports( request.fetchClauseType() )
				? new PaginationRenderingPlan.Window( true )
				: getDialect().getFetchClauseSupport().supports( FetchClauseType.ROWS_ONLY )
						? new PaginationRenderingPlan.OffsetFetch( true )
						: new PaginationRenderingPlan.LimitOffset();
	}

	@Override
	protected void renderCycleUsingClause(CteStatement cte) {
		if ( cte.getCyclePathColumn() == null ) {
			appendSql( " using " );
			appendSql( determineCyclePathColumnName( cte ) );
		}
		else {
			super.renderCycleUsingClause( cte );
		}
	}

	@Override
	protected void renderPartitionItem(Expression expression) {
		// We render an empty group instead of literals as some DBs don't support grouping by literals
		// Note that integer literals, which refer to select item positions, are handled in #visitGroupByClause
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

	@Override
	protected void renderLikePredicate(LikePredicate likePredicate) {
		// We need a custom implementation here because PostgreSQL
		// uses the backslash character as default escape character
		// According to the documentation, we can overcome this by specifying an empty escape character
		// See https://www.postgresql.org/docs/current/functions-matching.html#FUNCTIONS-LIKE
		likePredicate.getPattern().accept( this );
		if ( likePredicate.getEscapeCharacter() != null ) {
			appendSql( " escape " );
			likePredicate.getEscapeCharacter().accept( this );
		}
		else {
			appendSql( " escape ''" );
		}
	}

}
