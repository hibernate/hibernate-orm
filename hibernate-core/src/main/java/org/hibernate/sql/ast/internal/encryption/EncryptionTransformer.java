package org.hibernate.sql.ast.internal.encryption;

import java.util.ArrayList;
import java.util.List;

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
import org.hibernate.type.spi.TypeConfiguration;

/// Encrypts the values of an [@Encrypted][org.hibernate.annotations.Encrypted]
/// column using the native encryption functions of the database.
///
/// The stored value begins with the version of the key, which is always 1, and
/// a value with any other version is rejected.
public final class EncryptionTransformer implements ColumnValueTransformer {
	private static final int KEY_VERSION = 1;

	private final PatternRenderer encrypt;
	private final @Nullable PatternRenderer bulkEncrypt;
	private final PatternRenderer decrypt;
	private final List<KeyValue> keyMaterial;
	private final @Nullable BlindIndex index;

	/// @param binary whether the plaintext is binary, rather than character, data
	/// @param table the unquoted name of the table holding the ciphertext
	/// @param column the unquoted name of the column holding the ciphertext
	/// @param indexColumn the name of the column holding the blind index, if any
	public EncryptionTransformer(
			@Nonnull EncryptionSupport support,
			@Nonnull EncryptionKey key,
			boolean binary,
			@Nonnull TypeConfiguration types,
			@Nonnull String table,
			@Nonnull String column,
			@Nullable String indexColumn) {
		this.encrypt = new PatternRenderer( support.encryptPattern( binary, KEY_VERSION ) );
		final var bulkPattern = support.bulkEncryptPattern( binary, KEY_VERSION );
		this.bulkEncrypt = bulkPattern == null ? null : new PatternRenderer( bulkPattern );
		this.decrypt = new PatternRenderer( "case when ?1 is null then null when " + support.versionPattern()
				+ "=" + KEY_VERSION + " then " + support.decryptPattern( binary )
				+ " else " + support.failurePattern( binary ) + " end" );
		final var registry = types.getBasicTypeRegistry();
		final JdbcMapping textType = registry.resolve( StandardBasicTypes.STRING );
		final JdbcMapping binaryType = registry.resolve( StandardBasicTypes.BINARY );
		final List<KeyValue> keyMaterial = new ArrayList<>();
		for ( var material : support.getKeyMaterial() ) {
			keyMaterial.add( material == KeyMaterial.BASE64_KEY
					? new KeyValue( textType, key.text(), null )
					: new KeyValue( binaryType, null, key.bytes( material ) ) );
		}
		this.keyMaterial = List.copyOf( keyMaterial );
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
				indexKeyMaterial.add( new KeyValue( binaryType, null, key.indexBytes( material, table, column ) ) );
			}
			this.index = new BlindIndex( indexColumn, binaryType,
					new PatternRenderer( indexPattern ), List.copyOf( indexKeyMaterial ) );
		}
	}

	@Override
	public Expression read(ColumnReference column) {
		return new EncryptedExpression( column, decrypt, keyMaterial, column.getExpressionType(), null );
	}

	@Override
	public Expression write(Expression value) {
		return new EncryptedExpression( value, encrypt, keyMaterial, value.getExpressionType(), null );
	}

	@Override
	public Expression write(Expression value, ColumnReference rowIdentifier) {
		return bulkEncrypt == null ? write( value )
				: new EncryptedExpression( value, bulkEncrypt, keyMaterial, value.getExpressionType(), rowIdentifier );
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

	/// An HMAC-SHA256 of the value, keyed by a key derived for the column
	private record BlindIndex(String columnName, JdbcMapping jdbcMapping, PatternRenderer pattern, List<KeyValue> keyMaterial)
			implements Index {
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
