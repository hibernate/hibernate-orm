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

	EncryptionKeyParameter(@Nonnull JdbcMapping mapping, EncryptionKeys.Request request) {
		super( new SqlTypedMappingImpl( mapping ) );
		this.request = request;
	}

	@Override
	protected Object getSessionValue(@Nonnull SharedSessionContractImplementor session) {
		final var shared = session.getFactory().getEncryptionKeys().get( request );
		return shared != null ? shared
				: session.getLoadQueryInfluencers().getEncryptionKeys().resolve( request, session );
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
		final var key = getSessionValue( session );
		if ( key instanceof String text ) {
			statement.setString( position, text );
		}
		else {
			statement.setBytes( position, (byte[]) key );
		}
	}
}
