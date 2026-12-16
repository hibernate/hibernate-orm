package org.hibernate.dialect.encryption.internal;

import jakarta.annotation.Nullable;

import org.hibernate.jdbc.Work;

/// Encryption using the built-in pgcrypto functions of CockroachDB.
public final class CockroachDBEncryptionSupport extends PostgreSQLEncryptionSupport {
	public static final CockroachDBEncryptionSupport INSTANCE = new CockroachDBEncryptionSupport();

	private CockroachDBEncryptionSupport() {
	}

	// CockroachDB shares the pgcrypto expressions, but neither PostgreSQL's
	// logging settings nor its advisory locks for concurrent index creation.
	@Override
	public @Nullable Work getConnectionCheck() {
		return null;
	}

	@Override
	public @Nullable String keyRotationLockQuery(boolean release) {
		return null;
	}
}
