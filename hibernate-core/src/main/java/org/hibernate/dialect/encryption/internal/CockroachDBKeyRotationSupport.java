package org.hibernate.dialect.encryption.internal;

import jakarta.annotation.Nullable;

/// CockroachDB does not use PostgreSQL advisory locks during key rotation.
public final class CockroachDBKeyRotationSupport extends PostgreSQLKeyRotationSupport {
	public static final CockroachDBKeyRotationSupport INSTANCE = new CockroachDBKeyRotationSupport();

	private CockroachDBKeyRotationSupport() {
	}

	@Override
	public @Nullable String keyRotationLockQuery(boolean release) {
		return null;
	}
}
