package org.hibernate.encryption.spi;

import java.util.List;
import java.util.Objects;

import jakarta.annotation.Nullable;

import org.hibernate.Incubating;
import org.hibernate.Internal;
import org.hibernate.MappingException;
import org.hibernate.dialect.encryption.CiphertextFormat;
import org.hibernate.dialect.encryption.EncryptionOperations;
import org.hibernate.sql.ast.internal.encryption.EncryptionKey;

/// A single synchronous request for a master key. The service owns the
/// supplied array and may erase it as soon as [#supply] returns.
///
/// @since 8.1
@Incubating(since = "8.1")
public abstract sealed class KeyRequest<T> {
	private final @Nullable String tenant;
	private final int version;
	private @Nullable Thread owner = Thread.currentThread();
	private @Nullable T result;

	private KeyRequest(@Nullable String tenant, int version) {
		this.tenant = tenant;
		this.version = version;
	}

	/// The tenant identifier, or null for shared data.
	public final @Nullable String tenantIdentifier() {
		return tenant;
	}

	/// The requested master key version.
	public final int version() {
		return version;
	}

	/// Import the master key exactly once. Never retain the supplied array.
	public final void supply(byte[] masterKey) {
		if ( owner != Thread.currentThread() ) {
			throw new IllegalStateException( "Encryption key request is closed" );
		}
		owner = null;
		result = accept( EncryptionKey.of( masterKey, tenant ) );
	}

	abstract T accept(EncryptionKey key);

	@Internal
	public final T request(KeyManagementService service) {
		try {
			service.supplyKey( this );
			if ( result == null ) {
				throw new MappingException( "Key management service supplied no key" );
			}
			return result;
		}
		finally {
			owner = null;
			result = null;
		}
	}

	@Internal
	public static final class Database extends KeyRequest<EncryptionKey> {
		public Database(@Nullable String tenant, int version) {
			super( tenant, version );
		}

		@Override
		EncryptionKey accept(EncryptionKey key) {
			return key;
		}
	}

	@Internal
	public static final class Jvm extends KeyRequest<EncryptionOperations> {
		private final CiphertextFormat format;
		private final List<String> contexts;

		public Jvm(
				@Nullable String tenant,
				int version,
				CiphertextFormat format,
				List<String> contexts
		) {
			super( tenant, version );
			this.format = Objects.requireNonNull( format );
			this.contexts = List.copyOf( contexts );
		}

		@Override
		EncryptionOperations accept(EncryptionKey key) {
			return key.operations( version(), format, contexts );
		}
	}
}
