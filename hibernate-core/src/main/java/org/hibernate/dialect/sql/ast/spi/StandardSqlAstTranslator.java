package org.hibernate.dialect.sql.ast.spi;


import org.hibernate.Internal;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.query.SemanticException;
import org.hibernate.sql.ast.spi.Statement;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.exec.spi.JdbcOperation;
import org.hibernate.sql.exec.internal.JdbcOperationQuerySelect;

/**
 * The final phase of query translation. Here we take the SQL AST an
 * "interpretation". For a select query, that means an instance of
 * {@link JdbcOperationQuerySelect}.
 *
 * @author Christian Beikov
 */
public class StandardSqlAstTranslator<T extends JdbcOperation> extends AbstractSqlAstTranslator<T> {

	public StandardSqlAstTranslator(SqlAstTranslationRequest<? extends Statement, T> request) {
		super( request );
	}

	/**
	 * An unqualified column read for a simple locking statement. Such statements
	 * bind only the identifier and version, so the read cannot add parameters.
	 */
	@Internal
	public static String renderVersionColumn(EntityPersister persister) {
		final var version = persister.getVersionMapping();
		if ( version == null || version.getValueTransformer() == null ) {
			return persister.getVersionColumnName();
		}
		final var factory = persister.getFactory();
		final var request = new SqlAstTranslationRequest.Select( factory, new SelectStatement( new QuerySpec( true ) ) );
		final var sql = new StandardSqlAstTranslator<>( request );
		sql.renderColumnRead( new ColumnReference( (String) null, version ), null );
		if ( !sql.getParameterBinders().isEmpty() ) {
			throw new SemanticException( "A version column read cannot introduce JDBC parameters" );
		}
		return sql.getSql();
	}
}
