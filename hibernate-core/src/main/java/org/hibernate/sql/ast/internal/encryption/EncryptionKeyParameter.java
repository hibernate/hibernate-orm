package org.hibernate.sql.ast.internal.encryption;

import java.sql.PreparedStatement;
import java.sql.SQLException;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.internal.SqlTypedMappingImpl;
import org.hibernate.sql.exec.spi.SessionJdbcParameter;

public class EncryptionKeyParameter extends SessionJdbcParameter {
	private final EncryptionKey key;
	private final KeyMaterial material;

	public EncryptionKeyParameter(@Nonnull JdbcMapping mapping, @Nonnull EncryptionKey key, @Nonnull KeyMaterial material) {
		super( new SqlTypedMappingImpl( mapping ) );
		this.key = key;
		this.material = material;
	}

	@Override
	protected @Nonnull Object getSessionValue(@Nonnull SharedSessionContractImplementor session) {
		return material == KeyMaterial.BASE64_KEY ? key.text() : key.bytes( material );
	}

	/// The key is the same in every session, and must never be part of the
	/// key of a cached query result.
	@Override
	protected @Nullable Object getCacheKeyValue(@Nonnull SharedSessionContractImplementor session) {
		return null;
	}

	@Override
	public void bindSessionValue(
			@Nonnull PreparedStatement statement,
			int position,
			@Nonnull SharedSessionContractImplementor session) throws SQLException {
		// Deliberately bypass BasicBinder, which logs values at TRACE level.
		if ( material == KeyMaterial.BASE64_KEY ) {
			statement.setString( position, key.text() );
		}
		else {
			statement.setBytes( position, key.bytes( material ) );
		}
	}
}
