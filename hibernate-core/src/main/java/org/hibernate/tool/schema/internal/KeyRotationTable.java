package org.hibernate.tool.schema.internal;

import java.sql.Connection;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import jakarta.annotation.Nullable;

import org.hibernate.boot.Metadata;
import org.hibernate.boot.model.naming.NamingHelper;
import org.hibernate.boot.model.naming.internal.ColumnNameHelper;
import org.hibernate.boot.model.naming.internal.PhysicalNamingStrategyHelper;
import org.hibernate.boot.model.relational.QualifiedNameImpl;
import org.hibernate.boot.model.relational.QualifiedTableName;
import org.hibernate.boot.model.relational.SqlStringGenerationContext;
import org.hibernate.dialect.schema.spi.ExistenceCheckPlacement;
import org.hibernate.dialect.schema.spi.IndexColumn;
import org.hibernate.dialect.schema.spi.IndexDdlRequest;
import org.hibernate.dialect.schema.spi.IndexNameQualification;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.PhysicalTable;
import org.hibernate.mapping.Table;
import org.hibernate.mapping.UniqueKey;
import org.hibernate.sql.ast.internal.encryption.EncryptionTransformer;
import org.hibernate.tool.schema.spi.SchemaManagementException;

import static java.util.stream.Collectors.joining;
import static org.hibernate.sql.ast.internal.encryption.EncryptionTransformer.isUniqueIndex;
import static org.hibernate.sql.ast.internal.encryption.EncryptionTransformer.temporaryColumn;

/// Temporary copies of unique blind indexes. These are migration objects,
/// never part of normal schema creation, validation, or history mappings.
final class KeyRotationTable {
	private final PhysicalTable table;
	private final Metadata metadata;
	private final SqlStringGenerationContext context;
	private final Map<Column, Column> copies = new LinkedHashMap<>();
	private final List<UniqueKey> constraints = new ArrayList<>();

	KeyRotationTable(Table table, Metadata metadata, SqlStringGenerationContext context) {
		this.table = (PhysicalTable) table;
		this.metadata = metadata;
		this.context = context;
		for ( var column : table.getColumns() ) {
			final var index = column.getIndexColumn();
			if ( column.getValueTransformer() instanceof EncryptionTransformer
					&& index != null && isUniqueIndex( table, index ) ) {
				final var copy = temporaryColumn( index, context.getDialect(),
						metadata.getDatabase().getJdbcEnvironment().getIdentifierHelper().getPhysicalNameFactory() );
				if ( table.containsColumn( copy ) ) {
					throw new SchemaManagementException( "Mapped column conflicts with temporary column " + copy.getName() );
				}
				copies.put( index, copy );
			}
		}
		if ( !copies.isEmpty() ) {
			if ( table.getPrimaryKey() == null ) {
				throw new SchemaManagementException( "Key rotation requires a primary key on " + table.getName() );
			}
			for ( var index : copies.keySet() ) {
				if ( index.isUnique() ) {
					addConstraint( List.of( index ), false );
				}
			}
			for ( var key : table.getUniqueKeys().values() ) {
				addConstraint( key.getColumns(), key.isNullsNotDistinct() );
			}
			for ( var index : this.table.getIndexes().values() ) {
				if ( index.isUnique() && index.getSelectables().stream().anyMatch( copies::containsKey ) ) {
					if ( index.getSelectables().stream().anyMatch( selectable -> !(selectable instanceof Column) )
							|| index.getOptions() != null && !index.getOptions().isBlank() ) {
						throw new SchemaManagementException( "Cannot reproduce unique index " + index.getName() );
					}
					addConstraint( index.getSelectables().stream().map( Column.class::cast ).toList(), false );
				}
			}
		}
	}

	// Preserve every component of a composite natural id, including
	// unencrypted columns and other blind indexes.
	private void addConstraint(List<Column> columns, boolean nullsNotDistinct) {
		if ( columns.stream().anyMatch( copies::containsKey ) ) {
			final var constraint = new UniqueKey( table );
			for ( var column : columns ) {
				constraint.addColumn( copies.getOrDefault( column, column ) );
			}
			constraint.setNullsNotDistinct( nullsNotDistinct );
			final var names = constraint.getColumns().stream()
					.map( column -> ColumnNameHelper.identifier( column ) ).toList();
			final var name = NamingHelper.INSTANCE.generateHashedConstraintName(
					"UKR_",
					PhysicalNamingStrategyHelper.physicalIdentifier( table.getPhysicalName().objectName() ),
					names
			);
			if ( constraints.stream().noneMatch( existing -> name.equals( existing.getName() ) ) ) {
				constraint.setName( name );
				constraints.add( constraint );
			}
		}
	}

	@FunctionalInterface
	interface IndexCopier {
		void copy(Connection connection, Table table, String source, String target) throws SQLException;
	}

	void columns(Connection connection, boolean add) throws SQLException {
		if ( copies.isEmpty() ) {
			return;
		}
		if ( !add && !existingIndexes( connection ).isEmpty() ) {
			throw new SchemaManagementException( "Remove temporary indexes first on " + table.getName() );
		}
		try ( var statement = connection.createStatement() ) {
			final var dialect = context.getDialect();
			final var alter = dialect.getAlterTableSupport();
			final var prefix = alter.alterTableCommand( table.getQualifiedName( context ), ExistenceCheckPlacement.NONE );
			for ( var copy : columnChanges( statement, add ) ) {
				final var column = copy.getQuotedName( dialect );
				statement.execute( add
						? prefix + " " + alter.addColumnPrefix() + " " + column + " " + copy.getSqlType() + alter.addColumnSuffix()
						: prefix + " drop column " + column );
			}
		}
	}

	boolean hasColumns(Connection connection) throws SQLException {
		if ( copies.isEmpty() ) {
			return true;
		}
		try ( var statement = connection.createStatement() ) {
			return columnChanges( statement, true ).isEmpty();
		}
	}

	void indexes(Connection connection, IndexCopier copier, boolean create) throws SQLException {
		if ( !copies.isEmpty() ) {
			try ( var statement = connection.createStatement() ) {
				indexes( statement, copier, create );
			}
		}
	}

	private List<Column> columnChanges(Statement statement, boolean add) throws SQLException {
		final var name = table.getQualifiedName( context );
		final var changes = new ArrayList<Column>();
		try ( var rows = statement.executeQuery( "select * from " + name + " where 1=0" ) ) {
			final var result = rows.getMetaData();
			final var positions = new HashMap<String, Integer>();
			for ( int i = 1; i <= result.getColumnCount(); i++ ) {
				positions.put( result.getColumnName( i ), i );
			}
			for ( var entry : copies.entrySet() ) {
				final var copy = entry.getValue();
				final var target = positions.get( columnName( copy ) );
				if ( target != null ) {
					final var source = positions.get( columnName( entry.getKey() ) );
					if ( source == null || result.getColumnType( source ) != result.getColumnType( target )
							|| result.getPrecision( source ) != result.getPrecision( target )
							|| result.isNullable( target ) == ResultSetMetaData.columnNoNulls ) {
						throw new SchemaManagementException( "Conflicting temporary column " + copy.getName() + " on " + name );
					}
				}
				if ( add == ( target == null ) ) {
					changes.add( copy );
				}
			}
		}
		return changes;
	}

	private String columnName(Column column) {
		final var database = metadata.getDatabase();
		return database.getJdbcEnvironment().getIdentifierHelper()
				.toMetaDataObjectName( ColumnNameHelper.identifier( column ) );
	}

	private List<UniqueKey> existingIndexes(Connection connection) throws SQLException {
		final var environment = metadata.getDatabase().getJdbcEnvironment();
		final var helper = environment.getIdentifierHelper();
		final var qualifiers = environment.getNameQualifierSupport();
		final var name = qualifiedTableName();
		final var catalog = context.catalogWithDefault( name.getCatalogName() );
		final var schema = context.schemaWithDefault( name.getSchemaName() );
		final var columns = new TreeMap<String, Map<Integer, String>>( String.CASE_INSENSITIVE_ORDER );
		try ( var indexes = connection.getMetaData().getIndexInfo(
				!qualifiers.supportsCatalogs() ? null : catalog == null
						? connection.getCatalog() : helper.toMetaDataCatalogName( catalog ),
				!qualifiers.supportsSchemas() ? null : schema == null
						? connection.getSchema() : helper.toMetaDataSchemaName( schema ),
				helper.toMetaDataObjectName( name.getTableName() ),
				false,
				true
		) ) {
			while ( indexes.next() ) {
				final var index = indexes.getString( "INDEX_NAME" );
				if ( index != null && !indexes.getBoolean( "NON_UNIQUE" ) ) {
					columns.computeIfAbsent( index, ignored -> new TreeMap<>() )
							.put( indexes.getInt( "ORDINAL_POSITION" ), indexes.getString( "COLUMN_NAME" ) );
				}
			}
		}
		final var existing = new ArrayList<UniqueKey>();
		for ( var key : constraints ) {
			final var actual = columns.get( key.getName() );
			if ( actual != null ) {
				if ( !new ArrayList<>( actual.values() ).equals( key.getColumns().stream().map( this::columnName ).toList() ) ) {
					throw new SchemaManagementException( "Conflicting temporary index " + key.getName() );
				}
				existing.add( key );
			}
		}
		return existing;
	}

	private void indexes(Statement statement, IndexCopier copier, boolean create) throws SQLException {
		final var connection = statement.getConnection();
		final var dialect = context.getDialect();
		final var support = dialect.getIndexDdlSupport();
		final var name = table.getQualifiedName( context );
		final boolean online = check( connection, support.onlineIndexQuery(), name );
		final var missing = new ArrayList<>( constraints );
		final var existing = existingIndexes( connection );
		for ( var key : existing ) {
			final var qualified = qualifiedName( key );
			if ( !create || !check( connection, support.indexValidityQuery(), qualified ) ) {
				// A failed concurrent build can leave an invalid index behind.
				statement.execute( support.dropIndexCommand( name, key.getName(), qualified, online ) );
			}
			else {
				missing.remove( key );
			}
		}
		if ( !create || missing.isEmpty() ) {
			// A writer may already have switched to the new key. Never copy
			// the permanent hashes again after the indexes are in place.
			return;
		}
		for ( var entry : copies.entrySet() ) {
			copier.copy(
					connection,
					table,
					entry.getKey().getQuotedName( dialect ),
					entry.getValue().getQuotedName( dialect )
			);
		}
		for ( var key : missing ) {
			final var columns = key.getColumns().stream()
					.map( column -> new IndexColumn( column.getQuotedName( dialect ), column.isNullable() ) ).toList();
			final var request = new IndexDdlRequest( true, columns, online, key.isNullsNotDistinct() );
			final var index = support.nameQualification() == IndexNameQualification.QUALIFIED
					? qualifiedName( key ) : key.getName();
			statement.execute( support.createCommand( request ) + " " + index + " on " + name + " ("
					+ columns.stream().map( IndexColumn::expression ).collect( joining( ", " ) ) + ")"
					+ support.createTail( request ) );
		}
	}

	private QualifiedTableName qualifiedTableName() {
		final var name = table.getPhysicalName();
		return new QualifiedTableName(
				PhysicalNamingStrategyHelper.physicalIdentifier( name.catalogName() ),
				PhysicalNamingStrategyHelper.physicalIdentifier( name.schemaName() ),
				PhysicalNamingStrategyHelper.physicalIdentifier( name.objectName() )
		);
	}

	private String qualifiedName(UniqueKey key) {
		final var name = qualifiedTableName();
		return context.format( new QualifiedNameImpl(
				name.getCatalogName(),
				name.getSchemaName(),
				context.toIdentifier( key.getName() )
		) );
	}

	private static boolean check(Connection connection, @Nullable String sql, String name) throws SQLException {
		if ( sql == null ) {
			return true;
		}
		try ( var statement = connection.prepareStatement( sql ) ) {
			statement.setString( 1, name );
			try ( var result = statement.executeQuery() ) {
				return result.next() && result.getBoolean( 1 );
			}
		}
	}
}
