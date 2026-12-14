package org.hibernate.sql.ast.internal.encryption;

import java.sql.PreparedStatement;
import java.sql.SQLException;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.internal.SqlTypedMappingImpl;
import org.hibernate.sql.exec.spi.SessionJdbcParameter;

/// Key material bound to a JDBC parameter, as either text or bytes.
public class EncryptionKeyParameter extends SessionJdbcParameter {
	private final EncryptionKeys.Request request;
	private final boolean write;

	EncryptionKeyParameter(@Nonnull JdbcMapping mapping, EncryptionKeys.Request request, boolean write) {
		super( new SqlTypedMappingImpl( mapping ) );
		this.request = request;
		this.write = write;
	}

	@Override
	protected Object getSessionValue(@Nonnull SharedSessionContractImplementor session) {
		return resolve( session, request );
	}

	private static Object resolve(SharedSessionContractImplementor session, EncryptionKeys.Request request) {
		final var keys = session.getFactory().getExtension( EncryptionKeys.class );
		assert keys != null;
		final var shared = keys.get( request );
		return shared != null ? shared : SessionEncryptionKeys.get( session ).resolve( request, session );
	}

	/// The query cache already distinguishes tenants. Never include secret key material.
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
		final var key = write && SessionEncryptionKeys.get( session ).useNextKey( statement.getConnection(), session )
				? resolve( session, request.alternate() )
				: getSessionValue( session );
		if ( key instanceof String text ) {
			statement.setString( position, text );
		}
		else if ( key instanceof Integer version ) {
			statement.setInt( position, version );
		}
		else {
			statement.setBytes( position, (byte[]) key );
		}
	}
}
