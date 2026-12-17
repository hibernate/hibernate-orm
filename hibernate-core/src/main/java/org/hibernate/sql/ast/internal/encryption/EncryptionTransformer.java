package org.hibernate.sql.ast.internal.encryption;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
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
import org.hibernate.query.SemanticException;
import org.hibernate.query.sqm.produce.function.internal.PatternRenderer;
import org.hibernate.sql.ast.internal.encryption.EncryptionKeys.Request;
import org.hibernate.sql.ast.spi.model.ColumnValueParameter;
import org.hibernate.relational.naming.spi.PhysicalName;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.type.StandardBasicTypes;
import org.hibernate.type.spi.TypeConfiguration;

import static org.hibernate.sql.ast.internal.encryption.JvmEncryption.Binding.CURRENT_INDEX;
import static org.hibernate.sql.ast.internal.encryption.JvmEncryption.Binding.NEXT_INDEX;
import static org.hibernate.sql.ast.internal.encryption.JvmEncryption.Binding.WRITE_INDEX;

/// Encrypts the values of an [@Encrypted][org.hibernate.annotations.Encrypted]
/// column in the database or when binding and extracting JDBC values.
///
/// Reject stored values with an unknown format or key version.
public final class EncryptionTransformer implements ColumnValueTransformer, Serializable {
	@Serial
	private static final long serialVersionUID = 1L;
	private static final Pattern ARGUMENT = Pattern.compile( "\\?(\\d+|header|version)" );

	private final String entityName;
	private final String context;
	private final boolean binary;
	private final boolean jvmExecution;

	private final @Nullable Column indexColumn;

	private transient PatternRenderer encrypt;
	private transient @Nullable PatternRenderer bulkEncrypt;
	private transient PatternRenderer decrypt;
	private transient boolean rotating;
	private transient List<Request> writeKeys;
	private transient List<Request> readKeys;
	private transient @Nullable Index index;
	private transient @Nullable JvmEncryption jvm;
	private transient List<Index> writes = List.of();
	private transient @Nullable Set<Request> keyRequests;

	/// @param binary whether the plaintext is binary, rather than character, data
	/// @param context the encryption context of the attribute
	/// @param indexColumn the column holding the blind index, if any
	public EncryptionTransformer(
			@Nonnull String entityName,
			boolean binary,
			@Nonnull String context,
			@Nullable Column indexColumn,
			boolean jvmExecution
	) {
		this.entityName = entityName;
		this.context = context;
		this.binary = binary;
		this.indexColumn = indexColumn;
		this.jvmExecution = jvmExecution;
	}

	public JvmEncryption useJvmEncryption(Dialect dialect) {
		if ( jvm == null ) {
			jvm = new JvmEncryption( this, dialect );
		}
		return jvm;
	}

	public boolean isJvmEncryption() {
		return jvmExecution;
	}

	public @Nullable JvmEncryption jvm() {
		return jvm;
	}

	// Standalone schema actions only need the mapping. Build the SQL once,
	// before a session factory creates its runtime mapping model.
	synchronized Set<Request> initialize(
			Dialect dialect,
			TypeConfiguration types,
			KeyVersions versions,
			Map<String, Integer> contexts,
			PhysicalName.Factory physicalNames
	) {
		final int slot = jvm == null ? -1 : contexts.computeIfAbsent( context, ignored -> contexts.size() );
		if ( keyRequests != null ) {
			return keyRequests;
		}
		writes = List.of();
		final var support = dialect.getEncryptionSupport();
		rotating = versions.next() != null;
		final int primary = versions.current();
		final int writeVersion = rotating ? 0 : primary;
		final var registry = types.getBasicTypeRegistry();
		final JdbcMapping binaryType = registry.resolve( StandardBasicTypes.BINARY );
		if ( jvm != null ) {
			jvm.initialize( versions, slot );
			if ( indexColumn != null ) {
				initializeIndexes(
						dialect,
						physicalNames,
						binaryType,
						value -> jvm.index( value, binaryType, CURRENT_INDEX ),
						rotating ? value -> jvm.index( value, binaryType, NEXT_INDEX ) : null,
						value -> jvm.index( value, binaryType, WRITE_INDEX )
				);
			}
			return keyRequests = Set.of();
		}
		final var bindings = new Bindings( support );
		this.encrypt = new PatternRenderer( bindings.bind( support.encryptPattern( binary, writeVersion ), false ) );
		final var bulkPattern = support.bulkEncryptPattern( binary, writeVersion );
		this.bulkEncrypt = bulkPattern == null ? null : new PatternRenderer( bindings.bind( bulkPattern, false )
				.replace( "?row", "?" + ( bindings.keys.size() + 2 ) ) );
		this.writeKeys = List.copyOf( bindings.keys );
		if ( rotating ) {
			for ( var request : writeKeys ) {
				bindings.requests.add( request.alternate() );
			}
		}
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
		if ( indexColumn != null ) {
			final var indexPattern = support.indexPattern( binary );
			if ( indexPattern == null ) {
				throw new IllegalArgumentException( "Blind indexes are not supported" );
			}
			final var pattern = new PatternRenderer( indexPattern );
			final var materials = support.getIndexKeyMaterial();
			final var current = materials.stream().map( material -> bindings.key( material, false ) ).toList();
			final var next = rotating ? materials.stream().map( material -> bindings.key( material, true ) ).toList() : null;
			initializeIndexes(
					dialect,
					physicalNames,
					binaryType,
					value -> new EncryptedExpression( value, pattern, current, false, binaryType, null ),
					rotating ? value -> new EncryptedExpression( value, pattern, next, false, binaryType, null ) : null,
					value -> new EncryptedExpression( value, pattern, current, rotating, binaryType, null )
			);
		}
		return keyRequests = Set.copyOf( bindings.requests );
	}

	private void initializeIndexes(
			Dialect dialect,
			PhysicalName.Factory physicalNames,
			JdbcMapping binaryType,
			UnaryOperator<Expression> current,
			@Nullable UnaryOperator<Expression> next,
			UnaryOperator<Expression> write
	) {
		final var name = indexColumn.getQuotedName( dialect );
		final var alternate = next == null ? null : new BlindIndex( name, binaryType, next, null );
		index = new BlindIndex( name, binaryType, current, alternate );
		final var permanent = new BlindIndex( name, binaryType, write, null );
		writes = next == null ? List.of( permanent ) : List.of(
				permanent,
				new BlindIndex( temporaryColumn( indexColumn, dialect, physicalNames ).getQuotedName( dialect ), binaryType, current, null )
		);
	}

	public EncryptedAttributeDeclaration declaration() {
		return new EncryptedAttributeDeclaration(
				entityName,
				binary,
				jvmExecution,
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
		if ( jvm != null ) {
			throw new SemanticException( "Cannot use JVM-encrypted attribute '" + context + "' in a SQL expression" );
		}
		return new EncryptedExpression( column, decrypt, readKeys, false, column.getExpressionType(), null );
	}

	@Override
	public Expression write(Expression value) {
		if ( jvm != null ) {
			if ( value instanceof ColumnValueParameter ) {
				return value;
			}
			throw new SemanticException( "Cannot assign JVM-encrypted attribute '" + context + "' in bulk DML" );
		}
		return new EncryptedExpression( value, encrypt, writeKeys, rotating, value.getExpressionType(), null );
	}

	@Override
	public Expression write(Expression value, ColumnReference rowIdentifier) {
		return bulkEncrypt == null ? write( value )
				: new EncryptedExpression( value, bulkEncrypt, writeKeys, rotating, value.getExpressionType(), rowIdentifier );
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
		private final List<Request> keys = new ArrayList<>();
		private final Set<Request> requests = new HashSet<>();
		private final List<KeyMaterial> materials;

		Bindings(EncryptionSupport support) {
			materials = support.getKeyMaterial();
		}

		Request key(KeyMaterial material, boolean secondary) {
			final var request = new Request( entityName, context, material, secondary );
			requests.add( request );
			return request;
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

	/// An HMAC-SHA256 of the value, keyed by a key derived for the encryption context
	private record BlindIndex(
			String columnName,
			JdbcMapping jdbcMapping,
			UnaryOperator<Expression> expression,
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
			return expression.apply( value );
		}
	}
}
