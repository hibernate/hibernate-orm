package org.hibernate.sql.ast.internal.encryption;

import java.sql.Connection;
import java.sql.SQLException;

import jakarta.annotation.Nullable;

import org.hibernate.LockMode;
import org.hibernate.boot.model.relational.QualifiedTableName;
import org.hibernate.boot.model.relational.SqlStringGenerationContext;
import org.hibernate.encryption.internal.KeyVersions;
import org.hibernate.sql.SimpleSelect;
import org.hibernate.tool.schema.spi.SchemaManagementException;

/// One durable switch per physical schema. A writer holds a read lock on
/// the switch until commit, so advancing it drains all old-key transactions.
public enum KeyRotationPhase {
	PREPARED, SWITCHED, UPGRADED, COMPLETE;

	public static final String TABLE = "hibernate_key_upgrade";

	public static String tableName(SqlStringGenerationContext context) {
		return context.format( new QualifiedTableName( null, null, context.toIdentifier( TABLE ) ) );
	}

	/// Preparation does not know the key versions. The first writer or
	/// rotation action records them atomically, even when reusing a completed cycle.
	public static KeyRotationPhase resolve(
			Connection connection,
			SqlStringGenerationContext context,
			KeyVersions versions,
			LockMode lockMode
	) throws SQLException {
		final var table = tableName( context );
		final var sql = new SimpleSelect( context.getDialect() )
				.setTableName( table )
				.addColumn( "upgrade_phase" )
				.addWhereToken( "upgrade_id=1 and source_version=" + versions.current()
						+ " and target_version=" + versions.next() )
				.setLockMode( lockMode )
				.toStatementString();
		final var phase = read( connection, sql );
		if ( phase != null ) {
			return phase;
		}
		try ( var statement = connection.createStatement() ) {
			statement.executeUpdate( "update " + table + " set upgrade_phase='" + PREPARED
					+ "', source_version=" + versions.current() + ", target_version=" + versions.next()
					+ " where upgrade_id=1 and ((upgrade_phase='" + PREPARED + "' and source_version is null)"
					+ " or (upgrade_phase='" + COMPLETE + "' and target_version=" + versions.current() + "))" );
		}
		// If another transaction won, it must have selected the same pair.
		final var result = read( connection, sql );
		if ( result == null ) {
			throw new SchemaManagementException( "Key version differs from the prepared key rotation or preparation is incomplete" );
		}
		return result;
	}

	private static @Nullable KeyRotationPhase read(Connection connection, String sql) throws SQLException {
		try ( var statement = connection.createStatement();
				var rows = statement.executeQuery( sql ) ) {
			return rows.next() ? valueOf( rows.getString( 1 ) ) : null;
		}
	}
}
