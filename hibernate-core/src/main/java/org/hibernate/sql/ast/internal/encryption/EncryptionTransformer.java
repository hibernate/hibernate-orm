package org.hibernate.sql.ast.internal.encryption;

import java.util.ArrayList;
import java.util.List;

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
public final class EncryptionTransformer implements ColumnValueTransformer {
	private final PatternRenderer encrypt;
	private final PatternRenderer decrypt;
	private final EncryptionKey key;
	private final List<KeyMaterial> keyMaterial;
	private final JdbcMapping textType;
	private final JdbcMapping binaryType;

	/// @param binary whether the plaintext is binary, rather than character, data
	public EncryptionTransformer(
			EncryptionSupport support, EncryptionKey key, boolean binary, TypeConfiguration types) {
		this.encrypt = new PatternRenderer( support.encryptPattern( binary ) );
		this.decrypt = new PatternRenderer( support.decryptPattern( binary ) );
		this.key = key;
		this.keyMaterial = support.getKeyMaterial();
		final var registry = types.getBasicTypeRegistry();
		this.textType = registry.resolve( StandardBasicTypes.STRING );
		this.binaryType = registry.resolve( StandardBasicTypes.BINARY );
	}

	@Override
	public Expression read(ColumnReference column) {
		return new EncryptedExpression( column, decrypt, this );
	}

	@Override
	public Expression write(Expression value) {
		return new EncryptedExpression( value, encrypt, this );
	}

	/// The arguments of a pattern: the value followed by new parameters for
	/// the key material, for each occurrence in a statement
	List<Expression> arguments(Expression value) {
		final List<Expression> arguments = new ArrayList<>( keyMaterial.size() + 1 );
		arguments.add( value );
		for ( var material : keyMaterial ) {
			final var type = material == KeyMaterial.BASE64_KEY ? textType : binaryType;
			arguments.add( new EncryptionKeyParameter( type, key, material ) );
		}
		return arguments;
	}
}
