package org.hibernate.sql.ast.internal.encryption;

import java.sql.PreparedStatement;
import java.sql.SQLException;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.internal.SqlTypedMappingImpl;
import org.hibernate.sql.exec.spi.SessionJdbcParameter;

import static java.util.Objects.requireNonNull;

/// Key material bound to a JDBC parameter, as either text or bytes.
public class EncryptionKeyParameter extends SessionJdbcParameter {
	private final @Nullable String text;
	private final @Nullable byte[] bytes;

	EncryptionKeyParameter(@Nonnull JdbcMapping mapping, @Nullable String text, @Nullable byte[] bytes) {
		super( new SqlTypedMappingImpl( mapping ) );
		this.text = text;
		this.bytes = bytes;
	}

	@Override
	protected @Nonnull Object getSessionValue(@Nonnull SharedSessionContractImplementor session) {
		return text != null ? text : requireNonNull( bytes );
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
		if ( text != null ) {
			statement.setString( position, text );
		}
		else {
			statement.setBytes( position, bytes );
		}
	}
}
