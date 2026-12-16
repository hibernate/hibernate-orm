package org.hibernate.dialect.encryption.internal;

import jakarta.annotation.Nullable;

/// CockroachDB does not use PostgreSQL advisory locks during key rotation.
public final class CockroachDBEncryptionSupport extends PostgreSQLEncryptionSupport {
	public static final CockroachDBEncryptionSupport INSTANCE = new CockroachDBEncryptionSupport();

	private CockroachDBEncryptionSupport() {
	}

	@Override
	public @Nullable String keyRotationLockQuery(boolean release) {
		return null;
	}
}
