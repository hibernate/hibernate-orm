package org.hibernate.encryption.internal;

import java.sql.Connection;
import java.sql.SQLException;

import jakarta.annotation.Nonnull;

import org.hibernate.LockMode;
import org.hibernate.boot.model.relational.QualifiedTableName;
import org.hibernate.boot.model.relational.SqlStringGenerationContext;
import org.hibernate.sql.SimpleSelect;
import org.hibernate.tool.schema.spi.SchemaManagementException;

/// One durable switch per physical schema. Writers using the current key hold
/// a read lock until their transactions end, so the switch waits for them.
public enum KeyRotationPhase {
	PREPARED, SWITCHED, UPGRADED, COMPLETE;

	public static final @Nonnull String TABLE = "hibernate_key_upgrade";
	public static final @Nonnull String LOCK_TABLE = "hibernate_key_rotation_lock";

	public static @Nonnull String tableName(@Nonnull SqlStringGenerationContext context, @Nonnull String table) {
		return context.format( new QualifiedTableName( null, null, context.toIdentifier( table ) ) );
	}

	/// Preparation does not know the key versions. The first writer or
	/// rotation action records them atomically, even when reusing a completed cycle.
	public static void initialize(
			@Nonnull Connection connection,
			@Nonnull SqlStringGenerationContext context,
			@Nonnull KeyVersions versions
	) throws SQLException {
		final var table = tableName( context, TABLE );
		// Take the write lock directly. Two first writers upgrading shared
		// locks on the uninitialized row could deadlock.
		try ( var statement = connection.createStatement() ) {
			statement.executeUpdate( "update " + table + " set upgrade_phase='" + PREPARED
					+ "', source_version=" + versions.current() + ", target_version=" + versions.next()
					+ " where upgrade_id=1 and ((upgrade_phase='" + PREPARED + "' and source_version is null)"
					+ " or (upgrade_phase='" + COMPLETE + "' and target_version=" + versions.current() + "))" );
		}
	}

	/// Always validate the version pair, even if another writer initialized it.
	public static @Nonnull KeyRotationPhase resolve(
			@Nonnull Connection connection,
			@Nonnull SqlStringGenerationContext context,
			@Nonnull KeyVersions versions,
			@Nonnull LockMode lockMode
	) throws SQLException {
		final var dialect = context.getDialect();
		final var lock = dialect.getKeyRotationSupport().getKeyRotationLock();
		// A transaction snapshot might predate the switch even after acquiring
		// the table lock. Keep the locking read for such transactions.
		final boolean lockTable = lockMode == LockMode.PESSIMISTIC_READ && lock != null
				&& connection.getTransactionIsolation() == Connection.TRANSACTION_READ_COMMITTED;
		final var sql = new SimpleSelect( dialect )
				.setTableName( tableName( context, TABLE ) )
				.addColumn( "upgrade_phase" )
				.addWhereToken( "upgrade_id=1 and source_version=" + versions.current()
						+ " and target_version=" + versions.next() )
				.setLockMode( lockTable ? LockMode.NONE : lockMode )
				.toStatementString();
		final String phase;
		if ( lockTable ) {
			phase = lock.readPhase( connection, tableName( context, LOCK_TABLE ), sql );
		}
		else {
			try ( var statement = connection.createStatement();
					var rows = statement.executeQuery( sql ) ) {
				phase = rows.next() ? rows.getString( 1 ) : null;
			}
		}
		if ( phase == null ) {
			throw new SchemaManagementException( "Key version differs from the prepared key rotation or preparation is incomplete" );
		}
		return valueOf( phase );
	}
}
