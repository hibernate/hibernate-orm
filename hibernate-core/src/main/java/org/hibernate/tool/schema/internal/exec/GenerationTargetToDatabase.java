package org.hibernate.tool.schema.internal.exec;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

import org.hibernate.Internal;
import org.hibernate.engine.jdbc.internal.FormatStyle;
import org.hibernate.engine.jdbc.spi.SqlExceptionHelper;
import org.hibernate.engine.jdbc.spi.SqlStatementLogger;
import org.hibernate.resource.transaction.spi.DdlTransactionIsolator;
import org.hibernate.tool.schema.spi.CommandAcceptanceException;
import org.hibernate.tool.schema.spi.GenerationTarget;
import org.hibernate.tool.schema.spi.ScriptSourceInput;

import static org.hibernate.internal.CoreMessageLogger.CORE_LOGGER;
import static org.hibernate.tool.schema.internal.SchemaManagementLogging.SCHEMA_LOGGER;

/**
 * A {@link GenerationTarget} which exports DDL directly to the database.
 *
 * @author Steve Ebersole
 */
public class GenerationTargetToDatabase implements GenerationTarget {

	public final DdlTransactionIsolator ddlTransactionIsolator;
	private final boolean releaseAfterUse;

	private Statement jdbcStatement;
	private final boolean autocommit;

	public GenerationTargetToDatabase(DdlTransactionIsolator ddlTransactionIsolator) {
		this( ddlTransactionIsolator, true );
	}

	public GenerationTargetToDatabase(DdlTransactionIsolator ddlTransactionIsolator, boolean releaseAfterUse) {
		this( ddlTransactionIsolator, releaseAfterUse, true );
	}

	public GenerationTargetToDatabase(DdlTransactionIsolator ddlTransactionIsolator, boolean releaseAfterUse, boolean autocommit) {
		this.ddlTransactionIsolator = ddlTransactionIsolator;
		this.releaseAfterUse = releaseAfterUse;
		this.autocommit = autocommit;
	}

	private SqlStatementLogger getSqlStatementLogger() {
		return ddlTransactionIsolator.getJdbcContext().getSqlStatementLogger();
	}

	private SqlExceptionHelper getSqlExceptionHelper() {
		return ddlTransactionIsolator.getJdbcContext().getSqlExceptionHelper();
	}

	private Connection getIsolatedConnection() {
		return ddlTransactionIsolator.getIsolatedConnection( autocommit );
	}

	@Override
	public void prepare() {
	}

	@Override
	public void beforeScript(ScriptSourceInput scriptSource) {
		if ( scriptSource.exists() ) {
			SCHEMA_LOGGER.executingScript( scriptSource.getScriptDescription() );
		}
	}

	@Override
	public void accept(String command) {
		getSqlStatementLogger().logStatement( command, FormatStyle.NONE.getFormatter() );
		try {
			final var statement = jdbcStatement();
			statement.execute( command );
			logWarnings( statement );
		}
		catch (SQLException e) {
			throw new CommandAcceptanceException(
					"Error executing DDL \"" + command + "\" via JDBC [" + stripSql(e) + "]",
					e
			);
		}
	}

	/**
	 * Whether the given table currently holds at least one row.
	 *
	 * @param tableName The qualified, quoted name of the table
	 */
	@Internal
	public boolean hasRows(String tableName) throws SQLException {
		final String query = "select 1 from " + tableName;
		getSqlStatementLogger().logStatement( query, FormatStyle.NONE.getFormatter() );
		try ( var statement = getIsolatedConnection().createStatement() ) {
			statement.setMaxRows( 1 );
			try ( var resultSet = statement.executeQuery( query ) ) {
				return resultSet.next();
			}
		}
	}

	private void logWarnings(Statement statement) {
		try {
			final var warnings = statement.getWarnings();
			if ( warnings != null) {
				getSqlExceptionHelper().logAndClearWarnings( statement );
			}
		}
		catch( SQLException e ) {
			CORE_LOGGER.unableToLogSqlWarnings( e );
		}
	}

	/**
	 * Strip repetition of the SQL statement from h2 messages.
	 */
	private static String stripSql(SQLException e) {
		final String message = e.getMessage();
		final int index = message.indexOf( " SQL statement:" );
		return index > 0 ? message.substring( 0, index ) : message;
	}

	private Statement jdbcStatement() {
		if ( jdbcStatement == null ) {
			try {
				jdbcStatement = getIsolatedConnection().createStatement();
			}
			catch (SQLException e) {
				throw getSqlExceptionHelper()
						.convert( e, "Unable to create JDBC Statement for DDL execution" );
			}
		}

		return jdbcStatement;
	}

	@Override
	public void release() {
		if ( jdbcStatement != null ) {
			try {
				jdbcStatement.close();
				jdbcStatement = null;
			}
			catch (SQLException e) {
				throw getSqlExceptionHelper()
						.convert( e, "Unable to close JDBC Statement after DDL execution" );
			}
		}
		if ( releaseAfterUse ) {
			ddlTransactionIsolator.release();
		}
	}
}
