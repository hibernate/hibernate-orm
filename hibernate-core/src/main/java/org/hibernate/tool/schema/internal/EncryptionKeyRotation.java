package org.hibernate.tool.schema.internal;

import java.io.ByteArrayInputStream;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import jakarta.annotation.Nullable;

import org.hibernate.LockMode;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.model.relational.Database;
import org.hibernate.boot.model.relational.SqlStringGenerationContext;
import org.hibernate.boot.model.relational.internal.SqlStringGenerationContextImpl;
import org.hibernate.context.spi.MultiTenancy;
import org.hibernate.dialect.encryption.spi.KeyRotationSupport.KeyRotationBatch;
import org.hibernate.dialect.pagination.spi.PaginationRequest;
import org.hibernate.encryption.internal.Ciphertext;
import org.hibernate.encryption.internal.EncryptionMapping;
import org.hibernate.encryption.internal.KeyRotationPhase;
import org.hibernate.encryption.internal.KeySource;
import org.hibernate.encryption.internal.KeySource.Access;
import org.hibernate.encryption.internal.KeyVersions;
import org.hibernate.encryption.internal.VersionedEncryptionOperations;
import org.hibernate.jdbc.Work;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.DenormalizedTable;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.Table;
import org.hibernate.mapping.PhysicalTable;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.persister.state.internal.NativeTemporalStateManagement;
import org.hibernate.resource.transaction.spi.DdlTransactionIsolator;
import org.hibernate.tool.schema.Action;
import org.hibernate.tool.schema.spi.ContributableMatcher;
import org.hibernate.tool.schema.spi.SchemaFilter;
import org.hibernate.tool.schema.spi.SchemaManagementException;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.JavaType;

import static java.util.stream.Collectors.joining;
import static org.hibernate.tool.schema.internal.SchemaManagementLogging.SCHEMA_LOGGER;

/// Re-encrypt physical columns directly, including copies in audit and history
/// tables. Recompute blind indexes without firing entity events or creating revisions.
final class EncryptionKeyRotation {
	private static final VarHandle KEY_ACCESS;

	static {
		try {
			KEY_ACCESS = MethodHandles.privateLookupIn( KeySource.class, MethodHandles.lookup() )
					.findVarHandle( KeySource.class, "access", Access.class );
		}
		catch (ReflectiveOperationException e) {
			throw new ExceptionInInitializerError( e );
		}
	}

	private static final int BATCH_SIZE = 100;
	// Amortize the cost of creating, populating, and dropping a temporary table.
	private static final int BATCHES_BEFORE_BOOKMARKS = 4;

	private final Action action;
	private final boolean allTenantSpecific;
	private final List<KeyRotationTable> tables = new ArrayList<>();
	private final Metadata metadata;
	private final Database database;
	private final SqlStringGenerationContext context;
	private final WrapperOptions wrapperOptions;
	private final @Nullable Object tenantId;
	private final JavaType<Object> tenantType;
	private final @Nullable Access access;
	private final @Nullable KeySource.Scope selectedTenant;
	private final Map<TenantScope, List<EncryptedColumn>> columns = new LinkedHashMap<>();

	private record TenantScope(String query, String restriction, JdbcMapping mapping) {}
	private record EncryptedColumn(
			Table table,
			Column column,
			EncryptionMapping encryption,
			@Nullable TenantScope scope
	) {}

	EncryptionKeyRotation(
			Action action,
			Metadata metadata,
			Map<String, Object> options,
			SchemaFilter filter,
			ContributableMatcher inclusionFilter,
			@Nullable Object tenantId,
			JavaType<Object> tenantType
	) {
		this.action = action;
		this.metadata = metadata;
		database = metadata.getDatabase();
		if ( database.getDialect().getKeyRotationSupport() == null ) {
			throw new SchemaManagementException( "Key rotation is not supported by " + database.getDialect() );
		}
		this.tenantId = tenantId;
		this.tenantType = tenantType;
		context = SqlStringGenerationContextImpl.fromConfigurationMapForMigration(
				database.getJdbcEnvironment(),
				database,
				options
		);
		wrapperOptions = database.getTypeConfiguration().getWrapperOptions();
		final var registry = database.getServiceRegistry();
		final var tenancy = registry.requireService( MultiTenancy.class );
		// Preparing and removing temporary columns must not require encryption keys.
		access = action == Action.EXECUTE_KEY_ROTATION
				? (Access) KEY_ACCESS.get( registry.requireService( KeySource.class ) )
				: null;
		if ( tenantId != null && access != null ) {
			selectedTenant = access.forTenant( tenantId, tenancy.getTenantIdentifierResolver(), tenantType );
		}
		else {
			selectedTenant = null;
			if ( tenantId != null ) {
				validateSchemaTenant( tenancy, tenantId );
			}
		}
		allTenantSpecific = tenancy.isMultiTenancyEnabled() || tenancy.getTenantSchemaMapper() != null;
		if ( allTenantSpecific && tenantId == null ) {
			throw new SchemaManagementException( "A tenant identifier is required for a schema or database per tenant" );
		}
		if ( action != Action.EXECUTE_KEY_ROTATION && !allTenantSpecific && tenantId != null ) {
			throw new SchemaManagementException( "Temporary key rotation columns belong to the whole schema" );
		}
		for ( var namespace : database.getNamespaces() ) {
			if ( filter.includeNamespace( namespace ) ) {
				for ( var table : namespace.getTables() ) {
					if ( table instanceof PhysicalTable physicalTable && !table.isView()
							&& filter.includeTable( table ) && inclusionFilter.matches( physicalTable ) ) {
						if ( action == Action.EXECUTE_KEY_ROTATION ) {
							collectColumns( table, allTenantSpecific );
						}
						tables.add( new KeyRotationTable( table, metadata, context ) );
					}
				}
			}
		}
		if ( action == Action.EXECUTE_KEY_ROTATION && columns.isEmpty() ) {
			throw new SchemaManagementException( tenantId == null
					? "No encrypted columns to re-encrypt"
					: "No tenant-specific encrypted columns to re-encrypt" );
		}
	}

	private static void validateSchemaTenant(MultiTenancy tenancy, Object id) {
		final var resolver = tenancy.getTenantIdentifierResolver();
		if ( resolver != null ) {
			resolver.validateTenantIdentifier( id );
			if ( resolver.isRoot( id ) ) {
				throw new SchemaManagementException( "A root tenant cannot re-encrypt tenant-specific encrypted columns" );
			}
		}
	}

	void execute(
			Connection connection,
			@Nullable Work setup,
			Supplier<DdlTransactionIsolator> coordinator
	) throws SQLException {
		final var state = new KeyRotationState( database, context, connection );
		if ( action == Action.BEGIN_KEY_ROTATION ) {
			state.prepare( tables, coordinator );
		}
		else if ( action == Action.END_KEY_ROTATION ) {
			state.finish( tables );
		}
		else {
			rotate( state, connection, setup, coordinator );
		}
	}

	private void rotate(
			KeyRotationState state,
			Connection connection,
			@Nullable Work setup,
			Supplier<DdlTransactionIsolator> coordinator
	) throws SQLException {
		final var registry = database.getServiceRegistry();
		final var versions = registry.requireService( KeySource.class ).versions();
		if ( versions.next() == null ) {
			throw new SchemaManagementException( "Key rotation requires the current and next encryption keys" );
		}
		if ( !state.exists() ) {
			// Offline rotation. Two-key writers cannot proceed without the switch.
			migrate( connection, setup, versions );
		}
		else {
			state.coordinate( coordinator, lock -> {
				KeyRotationPhase.initialize( connection, context, versions );
				var phase = KeyRotationPhase.resolve( connection, context, versions, LockMode.NONE );
				if ( phase == KeyRotationPhase.PREPARED ) {
					for ( var table : tables ) {
						table.indexes( connection, this::copyIndex, true );
					}
					phase = state.advance( phase, KeyRotationPhase.SWITCHED );
				}
				if ( phase == KeyRotationPhase.SWITCHED ) {
					migrate( connection, setup, versions );
					if ( tenantId != null && !allTenantSpecific ) {
						// Another discriminator tenant might still use the old key.
						return;
					}
					phase = state.advance( phase, KeyRotationPhase.UPGRADED );
				}
				if ( phase == KeyRotationPhase.UPGRADED ) {
					for ( var table : tables ) {
						table.indexes( connection, this::copyIndex, false );
					}
					state.advance( phase, KeyRotationPhase.COMPLETE );
				}
			} );
		}
	}

	private void migrate(
			Connection connection,
			@Nullable Work setup,
			KeyVersions versions
	) throws SQLException {
		// Close the discovery queries before updating any rows. Resolve keys
		// once per tenant, even when it occurs in several mapped tables.
		final var byTenant = new LinkedHashMap<Object, List<EncryptedColumn>>();
		for ( var entry : columns.entrySet() ) {
			final var scope = entry.getKey();
			final var group = entry.getValue();
			if ( tenantId != null || scope == null ) {
				byTenant.computeIfAbsent( tenantId, ignored -> new ArrayList<>() ).addAll( group );
			}
			else {
				discoverTenants( connection, scope, group, byTenant );
			}
		}
		// Authorize every discovered tenant before requesting any keys or updating rows.
		assert access != null;
		final var resolver = database.getServiceRegistry().requireService( MultiTenancy.class )
				.getTenantIdentifierResolver();
		record Migration(@Nullable Object id, KeySource.Scope keys, List<EncryptedColumn> columns) {}
		final var migrations = new ArrayList<Migration>( byTenant.size() );
		for ( var entry : byTenant.entrySet() ) {
			final var id = entry.getKey();
			final var keys = selectedTenant != null ? selectedTenant
					: id == null ? access.forSharedData()
					: access.forTenant( id, resolver, tenantType );
			migrations.add( new Migration( id, keys, entry.getValue() ) );
		}
		for ( var migration : migrations ) {
			final var group = migration.columns();
			final var contexts = group.stream().map( c -> c.encryption().context() ).toList();
			final var operations = migration.keys().open( versions, contexts );
			for ( int slot = 0; slot < group.size(); slot++ ) {
				new ColumnRotation( group.get( slot ), operations, slot )
						.update( migration.id() ).rotate( connection, setup );
			}
		}
	}

	private void discoverTenants(
			Connection connection,
			TenantScope scope,
			List<EncryptedColumn> group,
			Map<Object, List<EncryptedColumn>> byTenant
	) throws SQLException {
		final var dialect = database.getDialect();
		final var predicate = group.stream()
				.map( c -> c.table().getQuotedName( dialect ) + "." + c.column().getQuotedName( dialect ) + " is not null" )
				.collect( joining( " or " ) );
		final var mapping = scope.mapping();
		try ( var statement = connection.prepareStatement( scope.query() + " where " + predicate );
				var rows = statement.executeQuery() ) {
			while ( rows.next() ) {
				final var value = mapping.getJdbcValueExtractor().extract( rows, 1, wrapperOptions );
				final var id = mapping.convertToDomainValue( value );
				if ( id == null ) {
					throw new SchemaManagementException( "Missing tenant identifier for encrypted data" );
				}
				byTenant.computeIfAbsent( id, ignored -> new ArrayList<>() ).addAll( group );
			}
		}
	}

	private void collectColumns(Table table, boolean allTenantSpecific) {
		for ( var column : table.getColumns() ) {
			if ( column.getValueTransformerFactory() instanceof EncryptionMapping encryption ) {
				final var entity = metadata.getEntityBinding( encryption.entityName() );
				final var tenant = entity.getTenantIdProperty();
				if ( tenantId == null || tenant != null || allTenantSpecific ) {
					if ( entity.getRootClass().getStateManagementType() == NativeTemporalStateManagement.class ) {
						throw new SchemaManagementException( "Cannot re-encrypt database-managed temporal history for "
								+ encryption.entityName() );
					}
					final var primaryKey = table.getPrimaryKey();
					if ( primaryKey == null || primaryKey.getColumns().isEmpty() ) {
						throw new SchemaManagementException( "Key rotation requires a primary key on " + table.getName() );
					}
					final var scope = tenant == null ? null : tenantScope( table, encryption, tenant );
					columns.computeIfAbsent( scope, ignored -> new ArrayList<>() )
							.add( new EncryptedColumn( table, column, encryption, scope ) );
				}
			}
		}
	}

	private TenantScope tenantScope(Table table, EncryptionMapping encryption, Property tenant) {
		final var dialect = database.getDialect();
		if ( tenant.getSelectables().get( 0 ) instanceof Column column ) {
			final var discriminator = column.getQuotedName( dialect );
			final var mapping = ( (BasicValue) tenant.getValue() ).resolve().getJdbcMapping();
			final var name = table.getQualifiedName( context );
			final var root = metadata.getEntityBinding( encryption.entityName() ).getRootClass();
			var source = table;
			while ( source instanceof DenormalizedTable union ) {
				source = union.getIncludedTable();
			}
			if ( ( source == root.getTable() || source == root.getAuxiliaryTable() )
					&& table.getColumns().stream().anyMatch( c -> c.getQuotedName( dialect ).equals( discriminator ) ) ) {
				return new TenantScope(
						"select distinct " + discriminator + " from " + name,
						discriminator + "=?",
						mapping
				);
			}
			// A column of the same name on a secondary table need not identify the tenant.
			for ( var fk : table.getForeignKeys() ) {
				final var owner = fk.getReferencedTable();
				if ( ( owner == root.getTable() || owner == root.getAuxiliaryTable() )
						&& ( fk.isReferenceToPrimaryKey() || fk.getReferencedColumns().equals( owner.getPrimaryKey().getColumns() ) )
						&& fk.getColumns().equals( table.getPrimaryKey().getColumns() )
						&& owner.getColumns().stream().anyMatch( c -> c.getQuotedName( dialect ).equals( discriminator ) ) ) {
					final var join = new StringBuilder();
					for ( int i = 0; i < fk.getColumnSpan(); i++ ) {
						if ( i > 0 ) {
							join.append( " and " );
						}
						join.append( "owner_." ).append( owner.getPrimaryKey().getColumn( i ).getQuotedName( dialect ) )
								.append( '=' ).append( table.getQuotedName( dialect ) ).append( '.' )
								.append( fk.getColumn( i ).getQuotedName( dialect ) );
					}
					final var ownerTable = owner.getQualifiedName( context ) + " owner_";
					final var ownerTenant = "owner_." + discriminator;
					return new TenantScope(
							"select distinct " + ownerTenant + " from " + name + " join " + ownerTable + " on " + join,
							"exists (select 1 from " + ownerTable + " where " + ownerTenant + "=? and " + join + ")",
							mapping
					);
				}
			}
		}
		throw new SchemaManagementException( "Cannot determine tenant ownership of " + table.getName() );
	}

	private void copyIndex(Connection connection, Table table, String source, String target) throws SQLException {
		// An old writer might have modified a row after a dual writer populated it.
		// Repair stale hashes as well as missing ones, using the current row value.
		final var mismatch = "(" + source + "<>" + target
				+ " or " + source + " is null and " + target + " is not null"
				+ " or " + target + " is null and " + source + " is not null)";
		new BatchedUpdate( table, target + "=" + source, mismatch, null, null ).copyIndexes( connection );
	}

	private final class ColumnRotation {
		private final EncryptedColumn target;
		private final VersionedEncryptionOperations operations;
		private final int slot;
		private final boolean lob;

		ColumnRotation(EncryptedColumn target, VersionedEncryptionOperations operations, int slot) {
			this.target = target;
			this.operations = operations;
			this.slot = slot;
			lob = target.column().isSqlTypeLob( metadata );
		}

		BatchedUpdate update(@Nullable Object id) {
			final var dialect = database.getDialect();
			final var value = target.column().getQuotedName( dialect );
			final var index = target.encryption().indexColumn();
			final var headerMatches = dialect.getKeyRotationSupport()
					.headerMatches( value, Ciphertext.header( operations.next().version() ), lob );
			final String restriction = "case when " + value + " is null then 0 when "
					+ headerMatches + " then 0 else 1 end=1";
			final var assignments = value + "=?" + ( index == null ? "" : "," + index.getQuotedName( dialect ) + "=?" );
			return new BatchedUpdate( target.table(), assignments, restriction, this, id );
		}

		void reencrypt(
				PreparedStatement statement,
				List<Object> ids,
				List<byte[]> stored,
				BatchedUpdate batch
		) throws SQLException {
			final var encryption = target.encryption();
			final var current = operations.current();
			final var next = operations.next();
			int idPosition = 0;
			for ( var value : stored ) {
				final var bytes = current.decrypt( slot, value );
				statement.setBytes( 1, next.encrypt( slot, bytes ) );
				int position = 2;
				if ( encryption.indexColumn() != null ) {
					statement.setBytes( position++, next.index( slot, bytes ) );
				}
				if ( batch.tenant != null ) {
					batch.bindTenant( statement, position++ );
				}
				if ( lob ) {
					// Oracle cannot bind a large byte array as RAW in the comparison predicate.
					statement.setBlob( position++, new ByteArrayInputStream( value ) );
				}
				else {
					statement.setBytes( position++, value );
				}
				for ( int i = 0; i < batch.idSize; i++ ) {
					statement.setObject( position++, ids.get( idPosition++ ) );
				}
				statement.addBatch();
			}
			statement.executeBatch();
		}
	}

	private final class BatchedUpdate {
		private final Table table;
		private final @Nullable ColumnRotation rotation;
		private final String name;
		private final List<String> ids;
		private final String restriction;
		private final String assignments;
		private final int idSize;
		private final @Nullable JdbcMapping tenant;
		private final @Nullable Object id;

		BatchedUpdate(
				Table table,
				String assignments,
				String restriction,
				@Nullable ColumnRotation rotation,
				@Nullable Object id
		) {
			this.table = table;
			this.rotation = rotation;
			this.id = id;
			final var scope = rotation == null ? null : rotation.target.scope();
			tenant = scope == null ? null : scope.mapping();
			final var dialect = database.getDialect();
			name = table.getQualifiedName( context );
			ids = table.getPrimaryKey().getColumns().stream().map( key -> key.getQuotedName( dialect ) ).toList();
			idSize = ids.size();
			this.assignments = assignments;
			this.restriction = scope == null ? restriction : restriction + " and " + scope.restriction();
		}

		private String updateSql(String seek) {
			final var dialect = database.getDialect();
			final var batch = new KeyRotationBatch(
					name,
					table.getQuotedName( dialect ),
					ids,
					assignments,
					restriction,
					seek,
					BATCH_SIZE
			);
			return dialect.getKeyRotationSupport().keyRotationUpdate( batch );
		}

		void rotate(Connection connection, @Nullable Work setup) throws SQLException {
			if ( setup != null ) {
				// PostgreSQL's tenant setting lasts only for the current transaction.
				connection.setAutoCommit( false );
			}
			try {
				rotateValues( connection, setup );
			}
			catch (SQLException | RuntimeException | Error failure) {
				if ( setup != null ) {
					try {
						connection.rollback();
					}
					catch (SQLException rollback) {
						failure.addSuppressed( rollback );
					}
				}
				throw failure;
			}
			finally {
				if ( setup != null ) {
					connection.setAutoCommit( true );
				}
			}
		}

		void copyIndexes(Connection connection) throws SQLException {
			// The first batches start at the beginning of the table. On large
			// tables, seek directly to each subsequent batch using a sparse list
			// of starting keys, instead of scanning an ever longer prefix.
			final boolean canSeek = database.getDialect().getLocalTemporaryTableStrategy() != null;
			final var update = updateSql( "" );
			try ( var statement = connection.prepareStatement( update ) ) {
				for ( int batch = 1; ; batch++ ) {
					final int count = statement.executeUpdate();
					// A concurrent writer may have deleted or replaced some or even
					// all of the selected rows. A short update need not be the last.
					final boolean done = count < BATCH_SIZE && !hasRemaining( connection );
					if ( done ) {
						return;
					}
					if ( canSeek && batch == BATCHES_BEFORE_BOOKMARKS ) {
						try ( var bookmarks = bookmarks( connection ) ) {
							if ( bookmarks != null ) {
								executeRemaining( connection, bookmarks );
								return;
							}
						}
					}
				}
			}
		}

		private @Nullable KeyRotationBookmarks bookmarks(Connection connection) throws SQLException {
			try {
				return new KeyRotationBookmarks( connection, metadata, table, ids );
			}
			catch (SQLException e) {
				// A user without temporary table privileges can still rotate keys.
				// Only the DDL is optional. Never retry a failed data update here.
				SCHEMA_LOGGER.debug( "Could not create temporary table for key rotation", e );
				return null;
			}
		}

		private void executeRemaining(
				Connection connection,
				KeyRotationBookmarks bookmarks
		) throws SQLException {
			final int batches;
			try ( var insert = connection.prepareStatement( bookmarks.populate( name, restriction, BATCH_SIZE ) ) ) {
				batches = insert.executeUpdate();
			}
			if ( batches != 0 ) {
				final var update = updateSql( bookmarks.seek() );
				try ( var statement = connection.prepareStatement( update ) ) {
					for ( int i = 0; i < batches; i++ ) {
						bookmarks.bind( statement, 1, 1L + (long) i * BATCH_SIZE );
						statement.executeUpdate();
					}
				}
				verify( connection );
			}
		}

		private void rotateValues(Connection connection, @Nullable Work setup) throws SQLException {
			final var dialect = database.getDialect();
			final var value = rotation.target.column().getQuotedName( dialect );
			final var matchValue = dialect.getKeyRotationSupport().ciphertextMatches( value, rotation.lob );
			final var columns = String.join( ",", ids );
			final var select = "select " + columns + "," + value + " from " + name + " where " + restriction;
			final var matchId = ids.stream().map( key -> key + "=?" ).collect( joining( " and " ) );
			// Don't overwrite a concurrent change made after reading this ciphertext.
			final var update = "update " + name + " set " + assignments + " where " + restriction
					+ " and " + matchValue + " and " + matchId;
			String comparison = ids.get( idSize - 1 ) + ">?";
			for ( int i = idSize - 2; i >= 0; i-- ) {
				comparison = ids.get( i ) + ">? or " + ids.get( i ) + "=? and (" + comparison + ")";
			}
			final var last = new ArrayList<Object>( idSize );
			boolean more;
			do {
				if ( setup != null ) {
					setup.execute( connection );
				}
				final var query = select + ( last.isEmpty() ? "" : " and (" + comparison + ")" ) + " order by " + columns;
				more = batch( connection, last, query, update );
				if ( !more && !last.isEmpty() ) {
					verify( connection );
				}
				if ( setup != null ) {
					connection.commit();
				}
			}
			while ( more );
		}

		private void verify(Connection connection) throws SQLException {
			if ( hasRemaining( connection ) ) {
				throw new SchemaManagementException( "Key rotation incomplete, check for old writers and retry" );
			}
		}

		private boolean hasRemaining(Connection connection) throws SQLException {
			final var query = "select 1 from " + name + " where " + restriction;
			try ( var statement = connection.prepareStatement( query ) ) {
				statement.setMaxRows( 1 );
				bindTenant( statement, 1 );
				try ( var rows = statement.executeQuery() ) {
					return rows.next();
				}
			}
		}

		private boolean batch(
				Connection connection,
				List<Object> last,
				String query,
				String update
		) throws SQLException {
			final var ids = new ArrayList<>( BATCH_SIZE * idSize );
			final var stored = new ArrayList<byte[]>( BATCH_SIZE );
			final var pagination = database.getDialect().getLimitHandler().processSql(
					new PaginationRequest( query, null, BATCH_SIZE, -1, null )
			);
			final var instructions = pagination.jdbcInstructions();
			try ( var statement = connection.prepareStatement( pagination.sql() ) ) {
				int position = 1;
				for ( int parameter : instructions.parametersAtStart() ) {
					statement.setInt( position++, parameter );
				}
				if ( tenant != null ) {
					bindTenant( statement, position++ );
				}
				for ( int i = 0; i < last.size(); i++ ) {
					statement.setObject( position++, last.get( i ) );
					if ( i < idSize - 1 ) {
						statement.setObject( position++, last.get( i ) );
					}
				}
				for ( int parameter : instructions.parametersAtEnd() ) {
					statement.setInt( position++, parameter );
				}
				if ( instructions.maxRows() != null ) {
					statement.setMaxRows( instructions.maxRows() );
				}
				try ( var rows = statement.executeQuery() ) {
					while ( rows.next() ) {
						for ( int i = 1; i <= idSize; i++ ) {
							ids.add( rows.getObject( i ) );
						}
						stored.add( rows.getBytes( idSize + 1 ) );
					}
				}
			}
			if ( ids.isEmpty() ) {
				return false;
			}
			last.clear();
			last.addAll( ids.subList( ids.size() - idSize, ids.size() ) );
			try ( var statement = connection.prepareStatement( update ) ) {
				rotation.reencrypt( statement, ids, stored, this );
			}
			return ids.size() == BATCH_SIZE * idSize;
		}

		private void bindTenant(PreparedStatement statement, int position) throws SQLException {
			if ( tenant != null ) {
				tenant.getJdbcValueBinder().bind(
						statement,
						tenant.convertToRelationalValue( id ),
						position,
						wrapperOptions
				);
			}
		}
	}
}
