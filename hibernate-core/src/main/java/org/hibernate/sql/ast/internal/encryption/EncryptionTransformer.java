package org.hibernate.sql.ast.internal.encryption;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.dialect.encryption.spi.EncryptionSupport;
import org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial;
import org.hibernate.metamodel.mapping.ColumnValueTransformer;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.query.sqm.produce.function.internal.PatternRenderer;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.type.StandardBasicTypes;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.spi.TypeConfiguration;

import static org.hibernate.sql.ast.internal.encryption.EncryptionKey.hmacSha256;

/// Encrypts the values of an [@Encrypted][org.hibernate.annotations.Encrypted]
/// column using the native encryption functions of the database.
///
/// A value is encrypted using the current key, and decrypted using the key with
/// the version stored with the value.
public final class EncryptionTransformer implements ColumnValueTransformer {
	private static final Pattern PARAMETER = Pattern.compile( "\\?(\\d+)" );

	private final PatternRenderer encrypt;
	private final List<KeyValue> encryptKeyMaterial;
	private final PatternRenderer decrypt;
	private final List<KeyValue> decryptKeyMaterial;
	private final @Nullable BlindIndex index;

	/// @param binary whether the plaintext is binary, rather than character, data
	/// @param table the unquoted name of the table holding the ciphertext
	/// @param column the unquoted name of the column holding the ciphertext
	/// @param indexColumn the name of the column holding the blind index, if any
	public EncryptionTransformer(
			@Nonnull EncryptionSupport support,
			@Nonnull EncryptionKeys keys,
			boolean binary,
			@Nonnull TypeConfiguration types,
			@Nonnull String table,
			@Nonnull String column,
			@Nullable String indexColumn) {
		final var registry = types.getBasicTypeRegistry();
		final JdbcMapping textType = registry.resolve( StandardBasicTypes.STRING );
		final JdbcMapping binaryType = registry.resolve( StandardBasicTypes.BINARY );

		final var current = keys.current();
		this.encrypt = new PatternRenderer( support.encryptPattern( binary, current.version() ) );
		this.encryptKeyMaterial = keyMaterial( support, current, textType, binaryType );

		// case when ?1 is null then null when version(?1)=v then decrypt_v(unversioned(?1)) ... else failure(?1) end
		final String version = support.versionPattern();
		final String ciphertext = support.unversionedPattern();
		final String decryptPattern = support.decryptPattern( binary );
		final var read = new StringBuilder( "case when ?1 is null then null" );
		final List<KeyValue> decryptKeyMaterial = new ArrayList<>();
		for ( var key : keys.all() ) {
			// The key material of each version follows that of the preceding versions
			final int offset = decryptKeyMaterial.size();
			read.append( " when " ).append( version ).append( '=' ).append( key.version() )
					.append( " then " )
					.append( substitute( decryptPattern, n -> n == 1 ? ciphertext : "?" + ( n + offset ) ) );
			decryptKeyMaterial.addAll( keyMaterial( support, key, textType, binaryType ) );
		}
		read.append( " else " ).append( support.failurePattern( binary ) ).append( " end" );
		this.decrypt = new PatternRenderer( read.toString() );
		this.decryptKeyMaterial = List.copyOf( decryptKeyMaterial );

		if ( indexColumn == null ) {
			this.index = null;
		}
		else {
			final String indexPattern = support.indexPattern( binary );
			if ( indexPattern == null ) {
				throw new IllegalArgumentException( "Blind indexes are not supported" );
			}
			final List<KeyValue> indexKeyMaterial = new ArrayList<>();
			for ( var material : support.getIndexKeyMaterial() ) {
				indexKeyMaterial.add( new KeyValue( binaryType, null, keys.indexBytes( material, table, column ) ) );
			}
			this.index = new BlindIndex( indexColumn, binaryType, new PatternRenderer( indexPattern ),
					List.copyOf( indexKeyMaterial ), support, binary,
					keys.indexBytes( KeyMaterial.INDEX_KEY, table, column ) );
		}
	}

	/// The key material of the given key, in the order of the parameters of the patterns
	private static @Nonnull List<KeyValue> keyMaterial(
			@Nonnull EncryptionSupport support,
			@Nonnull EncryptionKey key,
			@Nonnull JdbcMapping textType,
			@Nonnull JdbcMapping binaryType) {
		final List<KeyValue> keyMaterial = new ArrayList<>();
		for ( var material : support.getKeyMaterial() ) {
			keyMaterial.add( material == KeyMaterial.BASE64_KEY
					? new KeyValue( textType, key.text(), null )
					: new KeyValue( binaryType, null, key.bytes( material ) ) );
		}
		return List.copyOf( keyMaterial );
	}

	/// The given pattern, with each parameter `?n` replaced by the given text
	private static @Nonnull String substitute(@Nonnull String pattern, @Nonnull IntFunction<String> argument) {
		return PARAMETER.matcher( pattern )
				.replaceAll( match -> Matcher.quoteReplacement( argument.apply( Integer.parseInt( match.group( 1 ) ) ) ) );
	}

	@Override
	public @Nonnull Expression read(@Nonnull ColumnReference column) {
		return new EncryptedExpression( column, decrypt, decryptKeyMaterial, column.getExpressionType() );
	}

	@Override
	public @Nonnull Expression write(@Nonnull Expression value) {
		return new EncryptedExpression( value, encrypt, encryptKeyMaterial, value.getExpressionType() );
	}

	@Override
	public @Nullable Index getIndex() {
		return index;
	}

	/// The value of key material, bound to a new parameter for each occurrence
	/// in a statement
	record KeyValue(JdbcMapping type, @Nullable String text, @Nullable byte[] bytes) {
		EncryptionKeyParameter parameter() {
			return new EncryptionKeyParameter( type, text, bytes );
		}
	}

	/// An HMAC-SHA256 of the value, keyed by a key derived for the column, computed
	/// either by the database or, for the value of a parameter or literal, in Java
	private record BlindIndex(
			@Nonnull String columnName,
			@Nonnull JdbcMapping jdbcMapping,
			@Nonnull PatternRenderer pattern,
			@Nonnull List<KeyValue> keyMaterial,
			@Nonnull EncryptionSupport support,
			boolean binary,
			@Nonnull byte[] key)
			implements Index {
		@Override
		public @Nonnull String getColumnName() {
			return columnName;
		}

		@Override
		public @Nonnull JdbcMapping getJdbcMapping() {
			return jdbcMapping;
		}

		@Override
		public @Nonnull Expression of(@Nonnull Expression value) {
			return new EncryptedExpression( value, pattern, keyMaterial, jdbcMapping );
		}

		@Override
		public boolean isComputable(@Nonnull JdbcMapping type) {
			return type.getJdbcJavaType().getJavaTypeClass() == ( binary ? byte[].class : String.class );
		}

		@Override
		public @Nullable Object compute(@Nullable Object value, @Nonnull JdbcMapping type, @Nonnull WrapperOptions options) {
			if ( value == null ) {
				return null;
			}
			//noinspection unchecked
			final var javaType = (JavaType<Object>) type.getJdbcJavaType();
			final byte[] bytes = binary
					? support.indexedBytes( javaType.unwrap( value, byte[].class, options ) )
					: support.indexedBytes( javaType.unwrap( value, String.class, options ) );
			return bytes == null ? null : hmacSha256( key, bytes );
		}
	}
}
