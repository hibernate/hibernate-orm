package org.hibernate.tool.schema.internal;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.annotation.Nullable;

import org.hibernate.LockMode;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.model.relational.Database;
import org.hibernate.boot.model.relational.SqlStringGenerationContext;
import org.hibernate.boot.model.relational.internal.SqlStringGenerationContextImpl;
import org.hibernate.context.spi.MultiTenancy;
import org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial;
import org.hibernate.dialect.pagination.spi.PaginationRequest;
import org.hibernate.encryption.internal.Ciphertext;
import org.hibernate.encryption.internal.KeyVersions;
import org.hibernate.encryption.spi.KeyManagementService;
import org.hibernate.jdbc.Work;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.DenormalizedTable;
import org.hibernate.mapping.Property;
import org.hibernate.mapping.Table;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.persister.state.internal.NativeTemporalStateManagement;
import org.hibernate.resource.transaction.spi.DdlTransactionIsolator;
import org.hibernate.sql.ast.internal.encryption.DerivedKeys;
import org.hibernate.sql.ast.internal.encryption.EncryptionKeys.Request;
import org.hibernate.sql.ast.internal.encryption.EncryptionTransformer;
import org.hibernate.sql.ast.internal.encryption.KeyRotationPhase;
import org.hibernate.tool.schema.Action;
import org.hibernate.tool.schema.spi.ContributableMatcher;
import org.hibernate.tool.schema.spi.SchemaFilter;
import org.hibernate.tool.schema.spi.SchemaManagementException;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.JavaType;

import static java.util.stream.Collectors.joining;
import static org.hibernate.dialect.encryption.internal.NativeEncryptionSupport.MARIADB;
import static org.hibernate.dialect.encryption.internal.NativeEncryptionSupport.MYSQL;
import static org.hibernate.dialect.encryption.internal.NativeEncryptionSupport.SQL_SERVER;
import static org.hibernate.tool.schema.internal.SchemaManagementLogging.SCHEMA_LOGGER;

/// Re-encrypt physical columns directly, including copies in audit and history
/// tables. Recompute blind indexes without firing entity events or creating revisions.
final class EncryptionKeyRotation {
	private static final int BATCH_SIZE = 100;
	// Amortize the cost of creating, populating, and dropping a temporary table.
	private static final int BATCHES_BEFORE_BOOKMARKS = 4;
	private static final Pattern ARGUMENT = Pattern.compile( "\\?(\\d+)" );

	private final Action action;
	private final boolean allTenantSpecific;
	private final List<KeyRotationTable> tables = new ArrayList<>();
	private final Metadata metadata;
	private final Database database;
	private final SqlStringGenerationContext context;
	private final WrapperOptions wrapperOptions;
	private final @Nullable Object tenantId;
	private final JavaType<Object> tenantType;
	private final Map<TenantScope, List<EncryptedColumn>> columns = new LinkedHashMap<>();

	private record TenantScope(String query, String restriction, JdbcMapping mapping) {}
	private record EncryptedColumn(
			Table table,
			Column column,
			EncryptionTransformer encryption,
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
		this.tenantId = tenantId;
		this.tenantType = tenantType;
		context = SqlStringGenerationContextImpl.fromConfigurationMapForMigration(
				database.getJdbcEnvironment(),
				database,
				options
		);
		wrapperOptions = database.getTypeConfiguration().getWrapperOptions();
		final var tenancy = database.getServiceRegistry().requireService( MultiTenancy.class );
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
					if ( table.isPhysicalTable() && !table.isView()
							&& filter.includeTable( table ) && inclusionFilter.matches( table ) ) {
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

	boolean usesDatabaseEncryption() {
		return columns.values().stream().flatMap( List::stream )
				.anyMatch( column -> column.encryption().jvm() == null );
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
		final var kms = database.getServiceRegistry().requireService( KeyManagementService.class );
		final var versions = new KeyVersions( kms );
		if ( versions.next() == null ) {
			throw new SchemaManagementException( "Key rotation requires the current and next encryption keys" );
		}
		if ( !state.exists() ) {
			// Offline rotation. Two-key writers cannot proceed without the switch.
			migrate( connection, setup, kms );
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
					migrate( connection, setup, kms );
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
			KeyManagementService kms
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
		for ( var entry : byTenant.entrySet() ) {
			final var id = entry.getKey();
			final var keys = new DerivedKeys( kms, id == null ? null : tenantType.toString( id ) );
			for ( var column : entry.getValue() ) {
				new ColumnRotation( column, keys ).update( id ).execute( connection, setup );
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
			if ( column.getValueTransformer() instanceof EncryptionTransformer encryption ) {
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

	private TenantScope tenantScope(Table table, EncryptionTransformer encryption, Property tenant) {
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
		new BatchedUpdate( table, target + "=" + source, mismatch, List.of(), null, null, null ).execute( connection, null );
	}

	private final class ColumnRotation {
		private final EncryptedColumn target;
		private final DerivedKeys keys;
		private final List<Object> bindings = new ArrayList<>();

		ColumnRotation(EncryptedColumn target, DerivedKeys keys) {
			this.target = target;
			this.keys = keys;
		}

		BatchedUpdate update(@Nullable Object id) {
			final var dialect = database.getDialect();
			final var support = dialect.getEncryptionSupport();
			final var value = target.column().getQuotedName( dialect );
			final var encryption = target.encryption();
			final String restriction = "case when " + value + " is null then 0 when "
					+ support.headerMatchesPattern( keys.nextVersion() ).replace( "?1", value ) + " then 0 else 1 end=1";
			if ( encryption.jvm() != null ) {
				final var index = encryption.indexColumn();
				final var assignments = value + "=?" + (index == null ? "" : "," + index.getQuotedName( dialect ) + "=?");
				return new BatchedUpdate(
						target.table(),
						assignments,
						restriction,
						List.of(),
						target.scope(),
						id,
						this
				);
			}
			final var decrypt = support.decryptPattern( encryption.binary(), keys.currentVersion() );
			final var encrypt = support.encryptPattern( encryption.binary(), keys.nextVersion() );
			final Supplier<String> plaintext = () ->
					substitute( decrypt, support.getKeyMaterial(), false, () -> value );
			// MySQL evaluates assignments from left to right. Compute the new
			// index before overwriting the ciphertext from which it is derived.
			final var index = encryption.indexColumn();
			final var assignments = new StringBuilder();
			if ( index != null ) {
				final var hash = substitute(
						support.indexPattern( encryption.binary() ),
						support.getIndexKeyMaterial(),
						true,
						plaintext
				);
				assignments.append( index.getQuotedName( dialect ) ).append( '=' ).append( hash ).append( ',' );
			}
			final var expression = substitute( encrypt, support.getKeyMaterial(), true, plaintext );
			assignments.append( value ).append( '=' ).append( expression );
			return new BatchedUpdate( target.table(), assignments.toString(), restriction, bindings, target.scope(), id, null );
		}

		private byte[] key(KeyMaterial material, boolean next) {
			final var encryption = target.encryption();
			return (byte[]) keys.material( new Request( encryption.entityName(), encryption.context(), material, next ) );
		}

		// Re-encrypt the original bytes, preserving the database's character encoding.
		void reencrypt(
				PreparedStatement statement,
				List<Object> ids,
				List<byte[]> stored,
				BatchedUpdate batch
		) throws SQLException {
			final var encryption = target.encryption();
			final var format = encryption.jvm().format();
			final var oldKey = key( KeyMaterial.KEY, false );
			final var oldMac = key( KeyMaterial.MAC_KEY, false );
			final var newKey = key( KeyMaterial.KEY, true );
			final var newMac = key( KeyMaterial.MAC_KEY, true );
			final var indexKey = encryption.indexColumn() == null ? null : key( KeyMaterial.INDEX_KEY, true );
			int idPosition = 0;
			for ( var value : stored ) {
				final var bytes = format.decrypt( value, oldKey, oldMac, keys.currentVersion() );
				statement.setBytes( 1, format.encrypt( bytes, newKey, newMac, keys.nextVersion() ) );
				int position = 2;
				if ( indexKey != null ) {
					statement.setBytes( position++, Ciphertext.hmac( bytes, indexKey ) );
				}
				if ( batch.tenant != null ) {
					batch.bindTenant( statement, position++ );
				}
				statement.setBytes( position++, value );
				for ( int i = 0; i < batch.idSize; i++ ) {
					statement.setObject( position++, ids.get( idPosition++ ) );
				}
				statement.addBatch();
			}
			statement.executeBatch();
		}

		// Decryption may occur more than once in the encryption pattern.
		// Collect parameters in SQL order, including repeated occurrences.
		private String substitute(
				String pattern,
				List<KeyMaterial> materials,
				boolean secondary,
				Supplier<String> input
		) {
			return ARGUMENT.matcher( pattern ).replaceAll( match -> {
				final int argument = Integer.parseInt( match.group( 1 ) );
				if ( argument == 1 ) {
					return Matcher.quoteReplacement( input.get() );
				}
				final var material = materials.get( argument - 2 );
				final var encryption = target.encryption();
				final var request = new Request( encryption.entityName(), encryption.context(), material, secondary );
				bindings.add( keys.material( request ) );
				return "?";
			} );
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
		private final List<Object> bindings;

		BatchedUpdate(
				Table table,
				String assignments,
				String restriction,
				List<Object> bindings,
				@Nullable TenantScope scope,
				@Nullable Object id,
				@Nullable ColumnRotation rotation
		) {
			this.table = table;
			this.rotation = rotation;
			this.id = id;
			this.bindings = bindings;
			tenant = scope == null ? null : scope.mapping();
			final var dialect = database.getDialect();
			name = table.getQualifiedName( context );
			ids = table.getPrimaryKey().getColumns().stream().map( key -> key.getQuotedName( dialect ) ).toList();
			idSize = ids.size();
			this.assignments = assignments;
			this.restriction = scope == null ? restriction : restriction + " and " + scope.restriction();
		}

		// Select the batch inside the update. Recheck the version and tenant on
		// the target row, since a writer might have replaced a selected value.
		private String updateSql(String seek) {
			final var support = database.getDialect().getEncryptionSupport();
			final var columns = String.join( ",", ids );
			final var order = " order by " + columns;
			final var update = "update " + name + " set " + assignments;
			final var where = " where " + restriction;
			if ( support == MYSQL || support == MARIADB ) {
				return update + where + seek + order + " limit " + BATCH_SIZE;
			}
			if ( support == SQL_SERVER ) {
				// SQL Server does not support row constructors in an IN predicate.
				final var target = table.getQuotedName( database.getDialect() );
				final var alias = table.getName().equalsIgnoreCase( "batch_" ) ? "page_" : "batch_";
				final var match = ids.stream().map( key -> alias + "." + key + "=" + target + "." + key )
						.collect( joining( " and " ) );
				return update + where + " and exists (select 1 from (select top (" + BATCH_SIZE + ") " + columns
						+ " from " + name + where + seek + order + ") " + alias + " where " + match + ")";
			}
			final var key = idSize == 1 ? columns : "(" + columns + ")";
			return update + where + " and " + key + " in (select " + columns + " from " + name
					+ where + seek + order + " fetch first " + BATCH_SIZE + " rows only)";
		}

		private int bindUpdate(PreparedStatement statement) throws SQLException {
			int position = 1;
			for ( var key : bindings ) {
				if ( key instanceof String text ) {
					statement.setString( position++, text );
				}
				else {
					statement.setBytes( position++, (byte[]) key );
				}
			}
			if ( tenant != null ) {
				bindTenant( statement, position++ );
				final var support = database.getDialect().getEncryptionSupport();
				if ( support != MYSQL && support != MARIADB ) {
					bindTenant( statement, position++ );
				}
			}
			return position;
		}

		void execute(Connection connection, @Nullable Work setup) throws SQLException {
			if ( setup != null ) {
				// PostgreSQL's tenant setting lasts only for the current transaction.
				connection.setAutoCommit( false );
			}
			try {
				if ( rotation == null ) {
					executeDatabase( connection, setup );
				}
				else {
					executeJvm( connection, setup );
				}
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

		private void executeDatabase(Connection connection, @Nullable Work setup) throws SQLException {
			// The first batches start at the beginning of the table. On large
			// tables, seek directly to each subsequent batch using a sparse list
			// of starting keys, instead of scanning an ever longer prefix.
			final boolean canSeek = database.getDialect().getLocalTemporaryTableStrategy() != null;
			try ( var statement = connection.prepareStatement( updateSql( "" ) ) ) {
				bindUpdate( statement );
				for ( int batch = 1; ; batch++ ) {
					if ( setup != null ) {
						setup.execute( connection );
					}
					final int count = statement.executeUpdate();
					// A concurrent writer may have deleted or replaced some or even
					// all of the selected rows. A short update need not be the last.
					final boolean done = count < BATCH_SIZE && !hasRemaining( connection );
					if ( setup != null ) {
						connection.commit();
					}
					if ( done ) {
						return;
					}
					if ( canSeek && batch == BATCHES_BEFORE_BOOKMARKS ) {
						try ( var bookmarks = bookmarks( connection, setup ) ) {
							if ( bookmarks != null ) {
								executeRemaining( connection, setup, bookmarks );
								return;
							}
						}
					}
				}
			}
		}

		private @Nullable KeyRotationBookmarks bookmarks(
				Connection connection,
				@Nullable Work setup
		) throws SQLException {
			try {
				return new KeyRotationBookmarks( connection, metadata, table, ids );
			}
			catch (SQLException e) {
				// A user without temporary table privileges can still rotate keys.
				// Only the DDL is optional. Never retry a failed data update here.
				if ( setup != null ) {
					connection.rollback();
				}
				SCHEMA_LOGGER.debug( "Could not create temporary table for key rotation", e );
				return null;
			}
		}

		private void executeRemaining(
				Connection connection,
				@Nullable Work setup,
				KeyRotationBookmarks bookmarks
		) throws SQLException {
			if ( setup != null ) {
				setup.execute( connection );
			}
			final int batches;
			try ( var insert = connection.prepareStatement( bookmarks.populate( name, restriction, BATCH_SIZE ) ) ) {
				bindTenant( insert, 1 );
				batches = insert.executeUpdate();
			}
			if ( batches != 0 ) {
				try ( var update = connection.prepareStatement( updateSql( bookmarks.seek() ) ) ) {
					final int position = bindUpdate( update );
					for ( int i = 0; i < batches; i++ ) {
						if ( i > 0 && setup != null ) {
							connection.commit();
							setup.execute( connection );
						}
						bookmarks.bind( update, position, 1L + (long) i * BATCH_SIZE );
						update.executeUpdate();
					}
				}
				verify( connection );
			}
			if ( setup != null ) {
				connection.commit();
			}
		}

		private void executeJvm(Connection connection, @Nullable Work setup) throws SQLException {
			final var value = rotation.target.column().getQuotedName( database.getDialect() );
			final var columns = String.join( ",", ids );
			final var select = "select " + columns + "," + value + " from " + name + " where " + restriction;
			final var matchId = ids.stream().map( key -> key + "=?" ).collect( joining( " and " ) );
			// Don't overwrite a concurrent change made after reading this ciphertext.
			final var update = "update " + name + " set " + assignments + " where " + restriction
					+ " and " + value + "=? and " + matchId;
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
