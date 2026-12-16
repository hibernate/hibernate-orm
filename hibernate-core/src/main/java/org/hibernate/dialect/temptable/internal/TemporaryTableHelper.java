package org.hibernate.dialect.temptable.internal;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.SQLWarning;
import java.util.function.Consumer;
import java.util.function.Function;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.temptable.spi.TemporaryTableStrategy;
import org.hibernate.engine.jdbc.connections.spi.JdbcConnectionAccess;
import org.hibernate.engine.jdbc.internal.FormatStyle;
import org.hibernate.engine.jdbc.spi.JdbcServices;
import org.hibernate.engine.jdbc.spi.SqlExceptionHelper;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.service.ServiceRegistry;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.engine.transaction.jta.platform.spi.JtaPlatform;
import org.hibernate.jdbc.AbstractReturningWork;
import org.hibernate.jdbc.AbstractWork;
import org.hibernate.dialect.temptable.spi.TemporaryTableExporter;
import org.hibernate.resource.transaction.backend.jta.internal.JtaIsolationDelegate;
import org.hibernate.resource.transaction.spi.TransactionCoordinatorBuilder;

import static jakarta.transaction.Status.STATUS_NO_TRANSACTION;
import static org.hibernate.engine.jdbc.JdbcLogging.JDBC_LOGGER;
import static org.hibernate.engine.transaction.internal.jta.JtaStatusHelper.getStatus;
import static org.hibernate.internal.CoreMessageLogger.CORE_LOGGER;
import static org.hibernate.query.internal.QueryLogging.QUERY_MESSAGE_LOGGER;

/**
 * @author Steve Ebersole
 */
public class TemporaryTableHelper {

	public static final String SESSION_ID_COLUMN_NAME = "hib_sess_id";

	/**
	 * Choose storage for a mutation log or its staging tables. Prefer tables
	 * declared at startup, so a mutation does not need to issue DDL.
	 */
	public static TemporaryTableStrategy getMutationLogTableStrategy(Dialect dialect) {
		final var global = dialect.getGlobalTemporaryTableStrategy();
		if ( global != null ) {
			return global;
		}
		final var local = dialect.getLocalTemporaryTableStrategy();
		return local != null ? local : dialect.getPersistentTemporaryTableStrategy();
	}

	/**
	 * Run factory startup and shutdown DDL outside the caller's JTA transaction.
	 * Even acquiring the connection can enlist it in the current transaction.
	 */
	public static boolean executeDdl(
			SessionFactoryImplementor factory,
			JdbcConnectionAccess connectionAccess,
			Consumer<Connection> work,
			Runnable connectionUnavailable
	) {
		return executeDdl( factory.getServiceRegistry(), factory.getJdbcServices(), connectionAccess, work, connectionUnavailable );
	}

	/// Runs construction-time DDL before a factory instance is available.
	public static boolean executeDdl(
			ServiceRegistry registry,
			JdbcServices jdbcServices,
			JdbcConnectionAccess connectionAccess,
			Consumer<Connection> work,
			Runnable connectionUnavailable
	) {
		if ( registry.requireService( TransactionCoordinatorBuilder.class ).isJta() ) {
			final var platform = registry.requireService( JtaPlatform.class );
			final var manager = platform.retrieveTransactionManager();
			if ( manager != null ) {
				final var delegate = new JtaIsolationDelegate(
						connectionAccess,
						jdbcServices.getSqlExceptionHelper(),
						manager
				);
				return delegate.delegateCallable(
						() -> executeDdl( connectionAccess, work, connectionUnavailable ),
						false
				);
			}
			// A UserTransaction alone does not let us suspend the transaction.
			final var transaction = platform.retrieveUserTransaction();
			if ( transaction != null && getStatus( transaction ) != STATUS_NO_TRANSACTION ) {
				connectionUnavailable.run();
				return false;
			}
		}
		return executeDdl( connectionAccess, work, connectionUnavailable );
	}

	private static boolean executeDdl(
			JdbcConnectionAccess connectionAccess,
			Consumer<Connection> work,
			Runnable connectionUnavailable
	) {
		final Connection connection;
		try {
			connection = connectionAccess.obtainConnection();
		}
		catch (UnsupportedOperationException e) {
			// A user-supplied connection is unavailable during factory startup and shutdown.
			connectionUnavailable.run();
			return false;
		}
		catch (SQLException e) {
			QUERY_MESSAGE_LOGGER.unableToObtainIdTableConnection( e );
			return false;
		}

		try {
			work.accept( connection );
			return true;
		}
		finally {
			try {
				connectionAccess.releaseConnection( connection );
			}
			catch (SQLException e) {
				JDBC_LOGGER.unableToReleaseConnection( e );
			}
		}
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Creation

	public static void executePreparationCommand(
			Connection connection,
			String command,
			JdbcServices jdbcServices
	) throws SQLException {
		logStatement( command, jdbcServices );
		try ( var statement = connection.createStatement() ) {
			statement.executeUpdate( command );
			jdbcServices.getSqlExceptionHelper().handleAndClearWarnings( statement, WARNING_HANDLER );
		}
	}

	public static class TemporaryTableCreationWork extends AbstractReturningWork<Boolean> {
		private final TemporaryTable temporaryTable;
		private final TemporaryTableExporter exporter;
		private final JdbcServices jdbcServices;

		public TemporaryTableCreationWork(
				TemporaryTable temporaryTable,
				SessionFactoryImplementor sessionFactory) {
			this( temporaryTable, sessionFactory.getJdbcServices() );
		}

		public TemporaryTableCreationWork(
				TemporaryTable temporaryTable,
				JdbcServices jdbcServices) {
			this(
					temporaryTable,
					jdbcServices.getDialect().getTemporaryTableExporter(),
					jdbcServices
			);
		}

		public TemporaryTableCreationWork(
				TemporaryTable temporaryTable,
				TemporaryTableExporter exporter,
				SessionFactoryImplementor sessionFactory) {
			this( temporaryTable, exporter, sessionFactory.getJdbcServices() );
		}

		public TemporaryTableCreationWork(
				TemporaryTable temporaryTable,
				TemporaryTableExporter exporter,
				JdbcServices jdbcServices) {
			this.temporaryTable = temporaryTable;
			this.exporter = exporter;
			this.jdbcServices = jdbcServices;
		}

		@Override
		public Boolean execute(Connection connection) {
			try {
				final String creationCommand = exporter.getSqlCreateCommand( temporaryTable );
				try {
					executePreparationCommand( connection, creationCommand, jdbcServices );
					return Boolean.TRUE;
				}
				catch (SQLException e) {
					CORE_LOGGER.unableToCreateTempTable(
							temporaryTable.getQualifiedTableName(),
							creationCommand,
							e
					);
				}
			}
			catch( Exception e ) {
				CORE_LOGGER.errorCreatingTempTable( e );
			}
			return Boolean.FALSE;
		}
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Drop

	public static class TemporaryTableDropWork extends AbstractWork {
		private final TemporaryTable temporaryTable;
		private final TemporaryTableExporter exporter;
		private final JdbcServices jdbcServices;

		public TemporaryTableDropWork(
				TemporaryTable temporaryTable,
				SessionFactoryImplementor sessionFactory) {
			this( temporaryTable, sessionFactory.getJdbcServices() );
		}

		public TemporaryTableDropWork(
				TemporaryTable temporaryTable,
				JdbcServices jdbcServices) {
			this(
					temporaryTable,
					jdbcServices.getDialect().getTemporaryTableExporter(),
					jdbcServices
			);
		}

		public TemporaryTableDropWork(
				TemporaryTable temporaryTable,
				TemporaryTableExporter exporter,
				SessionFactoryImplementor sessionFactory) {
			this( temporaryTable, exporter, sessionFactory.getJdbcServices() );
		}

		public TemporaryTableDropWork(
				TemporaryTable temporaryTable,
				TemporaryTableExporter exporter,
				JdbcServices jdbcServices) {
			this.temporaryTable = temporaryTable;
			this.exporter = exporter;
			this.jdbcServices = jdbcServices;
		}

		@Override
		public void execute(Connection connection) {
			try {
				final String dropCommand = exporter.getSqlDropCommand( temporaryTable );
				logStatement( dropCommand, jdbcServices );
				try ( var statement = connection.createStatement() ) {
					statement.executeUpdate( dropCommand );
					jdbcServices.getSqlExceptionHelper()
							.handleAndClearWarnings( statement, WARNING_HANDLER );
				}
				catch (SQLException e) {
					CORE_LOGGER.unableToDropTempTable(
							temporaryTable.getQualifiedTableName(),
							dropCommand,
							e
					);
				}
			}
			catch( Exception e ) {
				CORE_LOGGER.errorDroppingTempTable( e );
			}
		}
	}


	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Clean

	public static void cleanTemporaryTableRows(
			TemporaryTable temporaryTable,
			TemporaryTableExporter exporter,
			Function<SharedSessionContractImplementor,String> sessionUidAccess,
			SharedSessionContractImplementor session) {
		final var jdbcCoordinator = session.getJdbcCoordinator();
		PreparedStatement preparedStatement = null;
		try {
			final String sql = exporter.getSqlTruncateCommand( temporaryTable, sessionUidAccess, session );
			preparedStatement = jdbcCoordinator.getStatementPreparer().prepareStatement( sql );
			if ( temporaryTable.getSessionUidColumn() != null ) {
				final String sessionUid = sessionUidAccess.apply( session );
				preparedStatement.setString( 1, sessionUid );
			}
			jdbcCoordinator.getResultSetReturn().executeUpdate( preparedStatement, sql );
		}
		catch( Throwable t ) {
			CORE_LOGGER.unableToCleanupTemporaryIdTable(t);
		}
		finally {
			if ( preparedStatement != null ) {
				try {
					jdbcCoordinator.getLogicalConnection().getResourceRegistry().release( preparedStatement );
				}
				catch( Throwable ignore ) {
					// ignore
				}
				jdbcCoordinator.afterStatementExecution();
			}
		}
	}

	/**
	 * Differs from
	 * {@link org.hibernate.engine.jdbc.spi.SqlExceptionHelper.StandardWarningHandler}
	 * because it logs only at DEBUG level.
	 */
	private static final SqlExceptionHelper.WarningHandler WARNING_HANDLER =
			new SqlExceptionHelper.WarningHandlerLoggingSupport() {
				public boolean doProcess() {
					return CORE_LOGGER.isDebugEnabled();
				}

				public void prepare(@Nonnull SQLWarning warning) {
					CORE_LOGGER.warningsCreatingTempTable( warning );
				}

				@Override
				protected void logWarning(@Nonnull String description, @Nullable String message) {
					CORE_LOGGER.debug( description );
					CORE_LOGGER.debug( message );
				}
			};


	private static void logStatement(String sql, JdbcServices jdbcServices) {
		jdbcServices.getSqlStatementLogger()
				.logStatement( sql, FormatStyle.BASIC.getFormatter() );
	}
}
