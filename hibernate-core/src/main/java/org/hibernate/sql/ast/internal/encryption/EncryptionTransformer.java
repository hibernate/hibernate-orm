package org.hibernate.sql.ast.internal.encryption;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.boot.model.naming.NamingHelper;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial;
import org.hibernate.dialect.encryption.spi.EncryptionSupport;
import org.hibernate.encryption.internal.KeyVersions;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.PhysicalTable;
import org.hibernate.mapping.Table;
import org.hibernate.metamodel.internal.EncryptedAttributeDeclaration;
import org.hibernate.metamodel.mapping.ColumnValueTransformer;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.query.sqm.produce.function.internal.PatternRenderer;
import org.hibernate.relational.naming.spi.PhysicalName;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.type.StandardBasicTypes;
import org.hibernate.type.spi.TypeConfiguration;

/// Encrypts the values of an [@Encrypted][org.hibernate.annotations.Encrypted]
/// column using the native encryption functions of the database.
///
/// Reject stored values with an unknown format or key version.
public final class EncryptionTransformer implements ColumnValueTransformer, Serializable {
	@Serial
	private static final long serialVersionUID = 1L;
	private static final Pattern ARGUMENT = Pattern.compile( "\\?(\\d+|header|version)" );

	private final String entityName;
	private final String context;
	private final boolean binary;

	private final @Nullable Column indexColumn;

	private transient PatternRenderer encrypt;
	private transient @Nullable PatternRenderer bulkEncrypt;
	private transient PatternRenderer decrypt;
	private transient List<KeyValue> writeKeys;
	private transient List<KeyValue> readKeys;
	private transient @Nullable BlindIndex index;
	private transient List<Index> writes;
	private transient @Nullable Set<EncryptionKeys.Request> keyRequests;

	/// @param binary whether the plaintext is binary, rather than character, data
	/// @param context the encryption context of the attribute
	/// @param indexColumn the column holding the blind index, if any
	public EncryptionTransformer(
			@Nonnull String entityName,
			boolean binary,
			@Nonnull String context,
			@Nullable Column indexColumn
	) {
		this.entityName = entityName;
		this.context = context;
		this.binary = binary;
		this.indexColumn = indexColumn;
	}

	// Standalone schema actions only need the mapping. Build the SQL once,
	// before a session factory creates its runtime mapping model.
	synchronized Set<EncryptionKeys.Request> initialize(
			Dialect dialect,
			TypeConfiguration types,
			KeyVersions versions,
			PhysicalName.Factory physicalNames
	) {
		if ( keyRequests != null ) {
			return keyRequests;
		}
		final var requests = new HashSet<EncryptionKeys.Request>();
		final var support = dialect.getEncryptionSupport();
		final boolean rotating = versions.next() != null;
		final int primary = versions.current();
		final int writeVersion = rotating ? 0 : primary;
		final var registry = types.getBasicTypeRegistry();
		final JdbcMapping binaryType = registry.resolve( StandardBasicTypes.BINARY );
		final var bindings = new Bindings( support, requests, types );
		this.encrypt = new PatternRenderer( bindings.bind( support.encryptPattern( binary, writeVersion ), false ) );
		final var bulkPattern = support.bulkEncryptPattern( binary, writeVersion );
		this.bulkEncrypt = bulkPattern == null ? null : new PatternRenderer( bindings.bind( bulkPattern, false )
				.replace( "?row", "?" + ( bindings.keys.size() + 2 ) ) );
		this.writeKeys = bindings.writeKeys( bindings.keys, rotating );
		bindings.keys.clear();
		String read = bindings.bind( support.decryptPattern( binary, primary ), false );
		if ( rotating ) {
			final int secondary = versions.next();
			read = "case when ?1 is null then null when " + bindings.bind( support.headerMatchesPattern( secondary ), true )
					+ " then " + bindings.bind( support.decryptPattern( binary, secondary ), true )
					+ " else " + read + " end";
		}
		this.decrypt = new PatternRenderer( read );
		this.readKeys = List.copyOf( bindings.keys );
		if ( indexColumn == null ) {
			this.index = null;
			writes = List.of();
		}
		else {
			final String indexPattern = support.indexPattern( binary );
			if ( indexPattern == null ) {
				throw new IllegalArgumentException( "Blind indexes are not supported" );
			}
			final var name = indexColumn.getQuotedName( dialect );
			final var pattern = new PatternRenderer( indexPattern );
			final var materials = support.getIndexKeyMaterial();
			final var alternate = !rotating ? null : new BlindIndex(
					name,
					binaryType,
					pattern,
					materials.stream().map( material -> bindings.key( material, true ) ).toList(),
					null
			);
			index = new BlindIndex(
					name,
					binaryType,
					pattern,
					materials.stream().map( material -> bindings.key( material, false ) ).toList(),
					alternate
			);
			final var permanent = new BlindIndex(
					name,
					binaryType,
					pattern,
					bindings.writeKeys( index.keyMaterial(), rotating ),
					null
			);
			writes = !rotating ? List.of( permanent ) : List.of(
					permanent,
					new BlindIndex(
							temporaryColumn( indexColumn, dialect, physicalNames ).getQuotedName( dialect ),
							binaryType,
							pattern,
							index.keyMaterial(),
							null
					)
			);
		}
		keyRequests = Set.copyOf( requests );
		return keyRequests;
	}

	public EncryptedAttributeDeclaration declaration() {
		return new EncryptedAttributeDeclaration(
				entityName,
				binary,
				context,
				indexColumn == null ? null : indexColumn.getQuotedName()
		);
	}

	public @Nullable Column indexColumn() {
		return indexColumn;
	}

	public static Column temporaryColumn(Column column, Dialect dialect, PhysicalName.Factory physicalNames) {
		final var candidate = column.getName() + "_old";
		final var name = candidate.length() <= dialect.getIdentifierSupport().getMaxIdentifierLength()
				? candidate
				: "hbi_" + NamingHelper.INSTANCE.hashedName( column.getQuotedName() );
		final var temporary = new Column( physicalNames.create( name, column.isQuoted() ) );
		temporary.setSqlType( column.getSqlType() );
		return temporary;
	}

	// Unique keys, including composite natural ids, are bound in a second pass.
	public static boolean isUniqueIndex(Table table, Column column) {
		return column.isUnique()
			|| table.getUniqueKeys().values().stream().anyMatch( key -> key.getColumns().contains( column ) )
			|| table instanceof PhysicalTable physicalTable
						&& physicalTable.getIndexes().values().stream()
								.anyMatch( key -> key.isUnique() && key.getSelectables().contains( column ) );
	}

	@Override
	public List<Index> getWriteIndexes() {
		if ( writes.size() == 2
				&& !isUniqueIndex( indexColumn.getValue().getColumnContainer().requireTable(), indexColumn ) ) {
			return List.of( writes.get( 0 ) );
		}
		return writes;
	}

	@Override
	public Expression read(ColumnReference column) {
		return new EncryptedExpression( column, decrypt, readKeys, column.getExpressionType(), null );
	}

	@Override
	public Expression write(Expression value) {
		return new EncryptedExpression( value, encrypt, writeKeys, value.getExpressionType(), null );
	}

	@Override
	public Expression write(Expression value, ColumnReference rowIdentifier) {
		return bulkEncrypt == null ? write( value )
				: new EncryptedExpression( value, bulkEncrypt, writeKeys, value.getExpressionType(), rowIdentifier );
	}

	@Override
	public @Nullable Index getIndex() {
		return index;
	}

	public String entityName() {
		return entityName;
	}

	public String context() {
		return context;
	}

	public boolean binary() {
		return binary;
	}

	/// Number the parameters of the combined pattern, keeping the key
	/// material of the two branches separate.
	private final class Bindings {
		private final List<KeyValue> keys = new ArrayList<>();
		private final List<KeyMaterial> materials;
		private final Set<EncryptionKeys.Request> requests;
		private final TypeConfiguration types;

		Bindings(EncryptionSupport support, Set<EncryptionKeys.Request> requests, TypeConfiguration types) {
			materials = support.getKeyMaterial();
			this.requests = requests;
			this.types = types;
		}

		List<KeyValue> writeKeys(List<KeyValue> keys, boolean rotating) {
			if ( !rotating ) {
				return List.copyOf( keys );
			}
			return keys.stream().map( key -> {
				requests.add( key.request().alternate() );
				return new KeyValue( key.type(), key.request(), true );
			} ).toList();
		}

		KeyValue key(KeyMaterial material, boolean secondary) {
			final var request = new EncryptionKeys.Request( entityName, context, material, secondary );
			requests.add( request );
			final JdbcMapping type = switch ( material ) {
				case BASE64_KEY -> types.getBasicTypeRegistry().resolve( StandardBasicTypes.STRING );
				case KEY_VERSION -> types.getBasicTypeRegistry().resolve( StandardBasicTypes.INTEGER );
				default -> types.getBasicTypeRegistry().resolve( StandardBasicTypes.BINARY );
			};
			return new KeyValue( type, request, false );
		}

		String bind(String pattern, boolean secondary) {
			return ARGUMENT.matcher( pattern ).replaceAll( match -> {
				final var argument = match.group( 1 );
				if ( argument.equals( "1" ) ) {
					return "?1";
				}
				final KeyMaterial material;
				if ( argument.equals( "header" ) ) {
					material = KeyMaterial.HEADER;
				}
				else if ( argument.equals( "version" ) ) {
					material = KeyMaterial.KEY_VERSION;
				}
				else {
					final int position = Integer.parseInt( argument ) - 2;
					if ( position == materials.size() ) {
						return "?row";
					}
					material = materials.get( position );
				}
				final var key = key( material, secondary );
				if ( !keys.contains( key ) ) {
					keys.add( key );
				}
				return "?" + ( keys.indexOf( key ) + 2 );
			} );
		}
	}

	/// The value of key material, bound to a new parameter for each occurrence
	/// in a statement
	record KeyValue(JdbcMapping type, EncryptionKeys.Request request, boolean write) {
		EncryptionKeyParameter parameter() {
			return new EncryptionKeyParameter( type, request, write );
		}
	}

	/// An HMAC-SHA256 of the value, keyed by a key derived for the encryption context
	private record BlindIndex(
			String columnName,
			JdbcMapping jdbcMapping,
			PatternRenderer pattern,
			List<KeyValue> keyMaterial,
			@Nullable Index alternate
	) implements Index {
		@Override
		public String getColumnName() {
			return columnName;
		}

		@Override
		public JdbcMapping getJdbcMapping() {
			return jdbcMapping;
		}

		@Override
		public Expression of(Expression value) {
			return new EncryptedExpression( value, pattern, keyMaterial, jdbcMapping, null );
		}
	}
}
