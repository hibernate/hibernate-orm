package org.hibernate.tool.schema.internal;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import org.hibernate.boot.Metadata;
import org.hibernate.mapping.Table;

import static org.hibernate.dialect.sql.ast.spi.ArithmeticSupport.ModuloForm.OPERATOR;
import static org.hibernate.dialect.sql.ast.spi.RowValueSupport.Feature.ORDERING_COMPARISON;
import static org.hibernate.type.SqlTypes.BIGINT;

/// A sparse list of starting keys for a large rotation. One ordered pass
/// records just the first key of each batch in a session-local table.
/// Only the ordinal of each batch needs to be bound to the update.
final class KeyRotationBookmarks implements AutoCloseable {
	private final Connection connection;
	private final boolean moduloOperator;
	private final String drop;
	private final String name;
	private final String columns;
	private final String ordinal;
	private final String seek;
	private final int parameters;

	KeyRotationBookmarks(Connection connection, Metadata metadata, Table table, List<String> ids) throws SQLException {
		final var dialect = metadata.getDatabase().getDialect();
		final var support = dialect.getKeyRotationSupport();
		final var strategy = dialect.getLocalTemporaryTableStrategy();
		this.connection = connection;
		moduloOperator = dialect.getArithmeticSupport().getModuloForm() == OPERATOR;
		name = strategy.adjustTemporaryTableName( "hr_" + UUID.randomUUID().toString().replace( "-", "" ).substring( 0, 16 ) );
		drop = strategy.getTemporaryTableDropCommand() + " " + name;
		final var order = String.join( ",", ids );
		ordinal = "row_number() over(order by " + order + ")";
		final var create = new StringBuilder( strategy.getTemporaryTableCreateCommand() )
				.append( ' ' ).append( name ).append( " (rn_ " )
				.append( metadata.getDatabase().getTypeConfiguration().getDdlTypeRegistry().getTypeName( BIGINT, dialect ) );
		if ( strategy.supportsTemporaryTablePrimaryKey() ) {
			create.append( " primary key" );
		}
		final var keys = new StringBuilder();
		final var projections = new StringBuilder();
		for ( int i = 0; i < ids.size(); i++ ) {
			final var column = table.getPrimaryKey().getColumn( i );
			create.append( ",k" ).append( i ).append( ' ' ).append( column.getSqlType( metadata ) )
					.append( strategy.getCreateTemporaryTableColumnAnnotation( column.getSqlTypeCode( metadata ) ) );
			if ( i > 0 ) {
				keys.append( ',' );
				projections.append( ',' );
			}
			projections.append( ids.get( i ) ).append( " as k" ).append( i );
			keys.append( 'k' ).append( i );
		}
		columns = projections.toString();
		create.append( ')' ).append( support.keyRotationBookmarkTableOptions() );
		if ( ids.size() > 1 && !dialect.getRowValueSupport().supports( ORDERING_COMPARISON ) ) {
			String comparison = ids.get( ids.size() - 1 ) + ">=" + component( ids.size() - 1 );
			for ( int i = ids.size() - 2; i >= 0; i-- ) {
				comparison = ids.get( i ) + ">" + component( i ) + " or " + ids.get( i )
						+ "=" + component( i ) + " and (" + comparison + ")";
			}
			seek = " and (" + comparison + ")";
			parameters = 2 * ids.size() - 1;
		}
		else {
			final var key = ids.size() == 1 ? order : "(" + order + ")";
			seek = " and " + key + ">=(select " + keys + " from " + name + " where rn_=?)";
			parameters = 1;
		}
		try ( var ddl = connection.createStatement() ) {
			ddl.execute( create.toString() );
		}
	}

	private String component(int index) {
		return "(select k" + index + " from " + name + " where rn_=?)";
	}

	String populate(String table, String restriction, int size) {
		final var remainder = moduloOperator ? "rn_%" + size : "mod(rn_," + size + ")";
		return "insert into " + name + " select * from (select " + ordinal + " as rn_," + columns
				+ " from " + table + " where " + restriction + ") ranked_ where " + remainder + "=1";
	}

	String seek() {
		return seek;
	}

	void bind(PreparedStatement update, int first, long row) throws SQLException {
		for ( int i = 0; i < parameters; i++ ) {
			update.setLong( first + i, row );
		}
	}

	@Override
	public void close() throws SQLException {
		try ( var statement = connection.createStatement() ) {
			statement.execute( drop );
		}
	}
}
