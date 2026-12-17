package org.hibernate.dialect.sql.ast.spi;


import org.hibernate.SPI;
import org.hibernate.StaleStateException;
import org.hibernate.jdbc.Expectation;
import org.hibernate.sql.ast.spi.Statement;
import org.hibernate.sql.exec.spi.JdbcOperation;
import org.hibernate.sql.ast.spi.model.ColumnValueBinding;
import org.hibernate.sql.ast.spi.model.OptionalTableUpdate;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.ast.spi.query.update.UpdateStatement;
import org.hibernate.sql.spi.mutation.MutationOperation;
import org.hibernate.sql.spi.mutation.jdbc.DeleteOrUpsertOperation;
import org.hibernate.sql.spi.mutation.jdbc.UpsertOperation;

import java.sql.PreparedStatement;
import java.util.List;

/**
 * @author Jan Schatteman
 */
@SPI({ SPI.Role.USE, SPI.Role.IMPLEMENT })
public abstract class SqlAstTranslatorWithOnDuplicateKeyUpdate<T extends JdbcOperation> extends AbstractSqlAstTranslator<T> {

	@SPI(SPI.Role.IMPLEMENT)
	public SqlAstTranslatorWithOnDuplicateKeyUpdate(SqlAstTranslationRequest<? extends Statement, T> request) {
		super( request );
	}

	/**
	 * Whether the columns assigned by the statement are qualified. An update of
	 * several tables, or with joins, qualifies them, since they are ambiguous when
	 * the target table is joined with itself.
	 */
	protected boolean isQualifiedAssignment() {
		final Statement statement = getStatement();
		return !( statement instanceof InsertSelectStatement )
			&& ( getAffectedTableNames().size() > 1
				|| statement instanceof UpdateStatement updateStatement && hasJoins( updateStatement ) );
	}

	private static boolean hasJoins(UpdateStatement updateStatement) {
		final var roots = updateStatement.getFromClause().getRoots();
		return roots.size() > 1
			|| roots.size() == 1 && roots.get( 0 ).hasRealJoins();
	}

	/**
	 * Create the MutationOperation for performing the DELETE or UPSERT
	 */
	public MutationOperation createMergeOperation(OptionalTableUpdate optionalTableUpdate) {
		assert optionalTableUpdate.getNumberOfOptimisticLockBindings() == 0;

		return DeleteOrUpsertOperation.create( optionalTableUpdate, () -> {
			renderUpsertStatement( optionalTableUpdate );
			return new UpsertOperation(
					optionalTableUpdate.getMutatingTable().getTableMapping(),
					optionalTableUpdate.getMutationTarget(),
					getSql(),
					new MySQLRowCountExpectation(),
					getParameterBinders()
			);
		} );
	}

	private static class MySQLRowCountExpectation implements Expectation {
		@Override
		public final void verifyOutcome(int rowCount, PreparedStatement statement, int batchPosition, String sql) {
			if ( rowCount > 2 ) {
				throw new StaleStateException(
						"Unexpected row count"
						+ " (the expected row count for an ON DUPLICATE KEY UPDATE statement should be either 0, 1 or 2 )"
						+ " [" + sql + "]"
				);
			}
		}
	}

	protected void renderUpsertStatement(OptionalTableUpdate optionalTableUpdate) {
		renderInsertInto( optionalTableUpdate );
		renderOnDuplicateKeyUpdate( optionalTableUpdate );
	}

	protected void renderInsertInto(OptionalTableUpdate optionalTableUpdate) {
		if ( optionalTableUpdate.getValueBindings().isEmpty() ) {
			appendSql( "insert ignore into " );
		}
		else {
			appendSql( "insert into " );
		}
		appendSql( optionalTableUpdate.getMutatingTable().getTableName() );
		appendSql( " " );

		final List<ColumnValueBinding> keyBindings = optionalTableUpdate.getKeyBindings();
		char separator = '(';
		for ( ColumnValueBinding keyBinding : keyBindings ) {
			appendSql( separator );
			appendSql( keyBinding.getColumnReference().getColumnExpression() );
			separator = ',';
		}

		boolean anyUpdatable = false;
		for ( ColumnValueBinding valueBinding : optionalTableUpdate.getValueBindings() ) {
			if ( valueBinding.isAttributeInsertable() ) {
				appendSql( ',' );
				appendSql( valueBinding.getColumnReference().getColumnExpression() );
			}
			anyUpdatable |= valueBinding.isAttributeUpdatable();
		}

		appendSql( ") values " );

		separator = '(';
		for ( ColumnValueBinding keyBinding : keyBindings ) {
			appendSql( separator );
			keyBinding.forAssignment().getValueExpression().accept( this );
			separator = ',';
		}

		for ( ColumnValueBinding valueBinding : optionalTableUpdate.getValueBindings() ) {
			if ( valueBinding.isAttributeInsertable() ) {
				appendSql( ',' );
				valueBinding.getValueExpression().accept( this );
			}
		}

		appendSql(")");
		if ( anyUpdatable ) {
			renderNewRowAlias();
		}
	}

	protected void renderNewRowAlias() {
	}

	protected void renderOnDuplicateKeyUpdate(OptionalTableUpdate optionalTableUpdate) {
		appendSql( " on duplicate key update" );
		if ( optionalTableUpdate.getValueBindings().stream()
					.anyMatch( ColumnValueBinding::isAttributeUpdatable ) ) {
			char separator = ' ';
			for ( ColumnValueBinding valueBinding : optionalTableUpdate.getValueBindings() ) {
				if ( valueBinding.isAttributeUpdatable() ) {
					appendSql( separator );
					appendSql( valueBinding.getColumnReference().getColumnExpression() );
					append( '=' );
					if ( valueBinding.isAttributeInsertable() ) {
						renderUpdateValue( valueBinding );
					}
					else {
						valueBinding.getValueExpression().accept( this );
					}
					separator = ',';
				}
			}
		}
		else {
			final String keyColName =
					optionalTableUpdate.getKeyBindings().get( 0 )
							.getColumnReference().getColumnExpression();
			appendSql( ' ' );
			appendSql( keyColName );
			appendSql( '=' );
			appendSql( keyColName );
		}
	}

	protected abstract void renderUpdateValue(ColumnValueBinding columnValueBinding);

}
