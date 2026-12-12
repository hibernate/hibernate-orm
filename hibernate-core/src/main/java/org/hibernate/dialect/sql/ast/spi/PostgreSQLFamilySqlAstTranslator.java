package org.hibernate.dialect.sql.ast.spi;

import org.hibernate.SPI;
import org.hibernate.jdbc.Expectation;
import org.hibernate.sql.ast.spi.Statement;
import org.hibernate.sql.ast.spi.model.ColumnValueBinding;
import org.hibernate.sql.ast.spi.model.OptionalTableUpdate;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.translation.Clause;
import org.hibernate.sql.exec.spi.JdbcOperation;

import static org.hibernate.SPI.Role.IMPLEMENT;
import static org.hibernate.SPI.Role.USE;

/// Supported SQL AST translator base for PostgreSQL-derived databases.
///
/// @since 8.0
/// @author Steve Ebersole
@SPI({ USE, IMPLEMENT })
public abstract class PostgreSQLFamilySqlAstTranslator<T extends JdbcOperation> extends SqlAstTranslatorWithMerge<T> {
	@SPI(IMPLEMENT)
	protected PostgreSQLFamilySqlAstTranslator(SqlAstTranslationRequest<? extends Statement, T> request) {
		super( request );
	}

	@Override
	protected void renderSelectExpression(Expression expression) {
		// The driver may leave the type of a timestamp parameter unspecified.
		if ( isInsertSelectParameter( expression )
				&& expression.getExpressionType().getSingleJdbcMapping().getJdbcType().isTemporal() ) {
			renderCasted( expression );
		}
		else {
			super.renderSelectExpression( expression );
		}
	}

	@Override
	@SPI(IMPLEMENT)
	protected void renderTableReferenceAlias(String alias, TableReferenceAliasContext context) {
		if ( context == TableReferenceAliasContext.INSERT_TARGET ) {
			appendSql( " as " );
			appendSql( alias );
		}
		else {
			super.renderTableReferenceAlias( alias, context );
		}
	}

	@Override
	protected Expectation expectation(OptionalTableUpdate optionalTableUpdate) {
		if ( optionalTableUpdate.getMutatingTable().isOptional() ) {
			return super.expectation( optionalTableUpdate );
		}
		return optionalTableUpdate.getValueBindings().stream()
					.anyMatch( ColumnValueBinding::isAttributeUpdatable )
				// Never need to retry the statement, since the on conflict clause can never fail due to concurrency
				? new Expectation.RowCount()
				// Without updatable bindings, the merge affects 0 rows when matched
				: new Expectation.OptionalRowCount();
	}

	@Override
	protected void renderMergeStatement(OptionalTableUpdate optionalTableUpdate) {
		if ( optionalTableUpdate.getMutatingTable().isOptional() ) {
			super.renderMergeStatement( optionalTableUpdate );
		}
		else {
			applySqlComment( optionalTableUpdate.getMutationComment() );
			appendSql( "insert into " );

			appendSql( optionalTableUpdate.getMutatingTable().getTableName() );
			registerAffectedTable( optionalTableUpdate.getMutatingTable().getTableName() );

			appendSql( ' ' );

			char separator = '(';
			boolean anyUpdatable = false;
			for ( ColumnValueBinding valueBinding : optionalTableUpdate.getValueBindings() ) {
				if ( valueBinding.isAttributeInsertable() ) {
					appendSql( separator );
					appendSql( valueBinding.getColumnReference().getColumnExpression() );
					separator = ',';
				}

				anyUpdatable |= valueBinding.isAttributeUpdatable();
			}
			for ( ColumnValueBinding keyBinding : optionalTableUpdate.getKeyBindings() ) {
				appendSql( separator );
				appendSql( keyBinding.getColumnReference().getColumnExpression() );
				separator = ',';
			}

			withClause( Clause.VALUES, () -> {
				appendSql( ") values " );
				char valueSeparator = '(';
				for ( ColumnValueBinding valueBinding : optionalTableUpdate.getValueBindings() ) {
					if ( valueBinding.isAttributeInsertable() ) {
						appendSql( valueSeparator );
						valueBinding.getValueExpression().accept( this );
						valueSeparator = ',';
					}
				}
				for ( ColumnValueBinding keyBinding : optionalTableUpdate.getKeyBindings() ) {
					appendSql( valueSeparator );
					keyBinding.getValueExpression().accept( this );
					valueSeparator = ',';
				}
			} );

			appendSql( ") on conflict " );
			separator = '(';
			for ( ColumnValueBinding keyBinding : optionalTableUpdate.getKeyBindings() ) {
				appendSql( separator );
				appendSql( keyBinding.getColumnReference().getColumnExpression() );
				separator = ',';
			}
			appendSql( ')' );

			appendSql( " do " );

			if ( anyUpdatable ) {
				appendSql( "update set" );

				separator = ' ';
				for ( ColumnValueBinding valueBinding : optionalTableUpdate.getValueBindings() ) {
					if ( valueBinding.isAttributeUpdatable() ) {
						appendSql( separator );
						appendSql( valueBinding.getColumnReference().getColumnExpression() );
						appendSql( '=' );
						if ( valueBinding.isAttributeInsertable() ) {
							renderMergeUpdateValue( valueBinding, optionalTableUpdate.getTableName(), "excluded" );
						}
						else {
							valueBinding.getValueExpression().accept( this );
						}
						separator = ',';
					}
				}

				if ( optionalTableUpdate.getNumberOfOptimisticLockBindings() != 0 ) {
					appendSql( " where" );
					String whereSeparator = " ";
					for ( ColumnValueBinding optimisticLockBinding : optionalTableUpdate.getOptimisticLockBindings() ) {
						appendSql( whereSeparator );
						if ( renderTenantRestriction( optimisticLockBinding, optionalTableUpdate.getTableName() ) ) {
							continue;
						}
						renderColumnRead( optimisticLockBinding.getColumnReference(), optionalTableUpdate.getTableName() );
						appendSql( "=" );
						optimisticLockBinding.getValueExpression().accept( this );
						whereSeparator = " and ";
					}
				}
			}
			else {
				appendSql( "nothing" );
			}
		}
	}
}
