package org.hibernate.encryption.spi;

import java.util.List;

import jakarta.annotation.Nullable;

import org.hibernate.Incubating;
import org.hibernate.Internal;
import org.hibernate.MappingException;
import org.hibernate.encryption.internal.EncryptionKey;
import org.hibernate.encryption.internal.EncryptionOperations;

/// A single synchronous request for a master key. The key manager owns the
/// supplied array and may erase it as soon as [#supply] returns.
///
/// @since 8.1
@Incubating(since = "8.1")
public final class KeyRequest {
	private final @Nullable String tenant;
	private final int version;
	private final List<String> contexts;
	private @Nullable Thread owner = Thread.currentThread();
	private @Nullable EncryptionOperations result;

	@Internal
	public KeyRequest(@Nullable String tenant, int version, List<String> contexts) {
		this.tenant = tenant;
		this.version = version;
		this.contexts = List.copyOf( contexts );
	}

	/// The tenant identifier, or null for shared data.
	public @Nullable String tenantIdentifier() {
		return tenant;
	}

	/// The requested master key version.
	public int version() {
		return version;
	}

	/// Import the master key exactly once. Never retain the supplied array.
	public void supply(byte[] masterKey) {
		if ( owner != Thread.currentThread() ) {
			throw new IllegalStateException( "Encryption key request is closed" );
		}
		owner = null;
		result = EncryptionKey.of( masterKey, tenant ).operations( version, contexts );
	}

	@Internal
	public EncryptionOperations request(KeyManager keyManager) {
		try {
			keyManager.supplyKey( this );
			if ( result == null ) {
				throw new MappingException( "Key manager supplied no key" );
			}
			return result;
		}
		finally {
			owner = null;
			result = null;
		}
	}
}
