package org.hibernate.tool.schema.internal;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.function.Supplier;

import jakarta.annotation.Nullable;

import org.hibernate.LockMode;
import org.hibernate.boot.model.relational.Database;
import org.hibernate.boot.model.relational.SqlStringGenerationContext;
import org.hibernate.dialect.encryption.spi.KeyRotationSupport.KeyRotationLock;
import org.hibernate.jdbc.Work;
import org.hibernate.resource.transaction.spi.DdlTransactionIsolator;
import org.hibernate.sql.SimpleSelect;
import org.hibernate.sql.ast.internal.encryption.KeyRotationPhase;
import org.hibernate.tool.schema.spi.SchemaManagementException;

import static org.hibernate.sql.ast.internal.encryption.KeyRotationPhase.COMPLETE;
import static org.hibernate.sql.ast.internal.encryption.KeyRotationPhase.LOCK_TABLE;
import static org.hibernate.sql.ast.internal.encryption.KeyRotationPhase.PREPARED;
import static org.hibernate.sql.ast.internal.encryption.KeyRotationPhase.SWITCHED;
import static org.hibernate.sql.ast.internal.encryption.KeyRotationPhase.TABLE;

/// By default the coordinator locks row 0 on a separate connection. DDL and data
/// batches commit independently on the schema tool connection. Writers lock
/// row 1 or a separate table so they can run while the coordinator holds row 0.
final class KeyRotationState {
	private final Database database;
	private final SqlStringGenerationContext context;
	private final Connection connection;
	private final String name;
	private final @Nullable KeyRotationLock rotationLock;

	KeyRotationState(Database database, SqlStringGenerationContext context, Connection connection) {
		this.database = database;
		this.context = context;
		this.connection = connection;
		name = KeyRotationPhase.tableName( context, TABLE );
		rotationLock = context.getDialect().getKeyRotationSupport().getKeyRotationLock();
	}

	boolean exists() throws SQLException {
		return exists( TABLE );
	}

	private boolean exists(String tableName) throws SQLException {
		final var query = context.getDialect().getKeyRotationSupport().keyRotationTableQuery();
		if ( query != null ) {
			try ( var statement = connection.prepareStatement( query ) ) {
				statement.setString( 1, KeyRotationPhase.tableName( context, tableName ) );
				try ( var rows = statement.executeQuery() ) {
					return rows.next() && rows.getBoolean( 1 );
				}
			}
		}
		final var environment = database.getJdbcEnvironment();
		final var helper = environment.getIdentifierHelper();
		final var qualifiers = environment.getNameQualifierSupport();
		final var catalog = context.getDefaultCatalog();
		final var schema = context.getDefaultSchema();
		final var table = helper.toMetaDataObjectName( context.toIdentifier( tableName ) );
		try ( var rows = connection.getMetaData().getTables(
				!qualifiers.supportsCatalogs() ? null : catalog == null
						? connection.getCatalog() : helper.toMetaDataCatalogName( catalog ),
				!qualifiers.supportsSchemas() ? null : schema == null
						? connection.getSchema() : helper.toMetaDataSchemaName( schema ),
				table,
				null
		) ) {
			while ( rows.next() ) {
				if ( table.equals( rows.getString( "TABLE_NAME" ) ) ) {
					return true;
				}
			}
			return false;
		}
	}

	private void createTable(String table, String columns) throws SQLException {
		if ( !exists( table ) ) {
			try ( var statement = connection.createStatement() ) {
				statement.execute( "create table " + KeyRotationPhase.tableName( context, table ) + " (" + columns + ")" );
			}
			catch (SQLException failure) {
				// Concurrent preparations may both try to create the same table.
				if ( !exists( table ) ) {
					throw failure;
				}
			}
		}
	}

	void prepare(List<KeyRotationTable> tables, Supplier<DdlTransactionIsolator> coordinator) throws SQLException {
		createTable(
				TABLE,
				"upgrade_id integer primary key, upgrade_phase varchar(16) not null,"
						+ " source_version integer, target_version integer"
		);
		if ( rotationLock != null ) {
			createTable( LOCK_TABLE, "lock_id integer" );
		}
		if ( !hasCoordinator() ) {
			try ( var statement = connection.createStatement() ) {
				statement.executeUpdate( "insert into " + name + " values (0,'COORDINATOR',null,null)" );
			}
			catch (SQLException failure) {
				if ( !hasCoordinator() ) {
					throw failure;
				}
			}
		}
		coordinate( coordinator, lock -> {
			final var phase = phase();
			for ( var table : tables ) {
				if ( phase == null || phase == PREPARED || phase == COMPLETE ) {
					table.columns( connection, true );
				}
				else if ( !table.hasColumns( connection ) ) {
					throw new SchemaManagementException( "Missing temporary column after switching encryption keys" );
				}
			}
			// Publish only after all columns exist. Repeating preparation must
			// never reset an active or completed rotation.
			if ( phase == null ) {
				try ( var statement = connection.createStatement() ) {
					statement.executeUpdate( "insert into " + name + " values (1,'" + PREPARED + "',null,null)" );
				}
			}
		} );
	}

	private boolean hasCoordinator() throws SQLException {
		try ( var statement = connection.createStatement();
				var rows = statement.executeQuery( "select upgrade_phase from " + name + " where upgrade_id=0" ) ) {
			return rows.next() && "COORDINATOR".equals( rows.getString( 1 ) );
		}
	}

	void finish(List<KeyRotationTable> tables) throws SQLException {
		if ( exists() ) {
			if ( phase() != COMPLETE ) {
				throw new SchemaManagementException( "The key rotation has not completed for the whole schema" );
			}
			for ( var table : tables ) {
				table.columns( connection, false );
			}
			try ( var statement = connection.createStatement() ) {
				if ( rotationLock != null && exists( LOCK_TABLE ) ) {
					statement.execute( "drop table " + KeyRotationPhase.tableName( context, LOCK_TABLE ) );
				}
				statement.execute( "drop table " + name );
			}
		}
	}

	private @Nullable KeyRotationPhase phase() throws SQLException {
		try ( var statement = connection.createStatement();
				var rows = statement.executeQuery( "select upgrade_phase from " + name + " where upgrade_id=1" ) ) {
			return rows.next() ? KeyRotationPhase.valueOf( rows.getString( 1 ) ) : null;
		}
	}

	KeyRotationPhase advance(KeyRotationPhase from, KeyRotationPhase to) throws SQLException {
		final var sql = "update " + name + " set upgrade_phase='" + to
				+ "' where upgrade_id=1 and upgrade_phase='" + from + "'";
		final int count;
		if ( to == SWITCHED && rotationLock != null ) {
			count = rotationLock.switchPhase( connection, KeyRotationPhase.tableName( context, LOCK_TABLE ), sql );
		}
		else {
			try ( var statement = connection.createStatement() ) {
				count = statement.executeUpdate( sql );
			}
		}
		if ( count != 1 ) {
			throw new SchemaManagementException( "Unexpected key rotation phase" );
		}
		return to;
	}

	void coordinate(Supplier<DdlTransactionIsolator> coordinator, Work work) throws SQLException {
		final var support = context.getDialect().getKeyRotationSupport();
		final var acquire = support.keyRotationLockQuery( false );
		if ( acquire != null ) {
			lock( acquire );
			try {
				work.execute( connection );
			}
			finally {
				lock( support.keyRotationLockQuery( true ) );
			}
			return;
		}
		try ( var isolator = coordinator.get() ) {
			final var lock = isolator.getIsolatedConnection( false );
			if ( lock == connection || lock.getAutoCommit() ) {
				throw new SchemaManagementException( "Online key rotation requires a separate coordinator connection" );
			}
			final var schema = database.getJdbcEnvironment().getNameQualifierSupport().supportsSchemas()
					? connection.getSchema() : null;
			final var original = schema == null ? null : lock.getSchema();
			try {
				if ( schema != null && !schema.equals( original ) ) {
					lock.setSchema( schema );
				}
				final var sql = new SimpleSelect( context.getDialect() )
						.setTableName( name )
						.addColumn( "upgrade_phase" )
						.addWhereToken( "upgrade_id=0" )
						.setLockMode( LockMode.PESSIMISTIC_WRITE )
						.toStatementString();
				try ( var statement = lock.createStatement();
						var rows = statement.executeQuery( sql ) ) {
					if ( !rows.next() || !"COORDINATOR".equals( rows.getString( 1 ) ) ) {
						throw new SchemaManagementException( "Run begin-key-rotation to finish preparation" );
					}
				}
				work.execute( lock );
			}
			finally {
				lock.rollback();
				if ( schema != null && !schema.equals( original ) ) {
					lock.setSchema( original );
				}
			}
		}
	}

	private void lock(String sql) throws SQLException {
		try ( var statement = connection.prepareStatement( sql ) ) {
			statement.setString( 1, name );
			statement.execute();
		}
	}
}
