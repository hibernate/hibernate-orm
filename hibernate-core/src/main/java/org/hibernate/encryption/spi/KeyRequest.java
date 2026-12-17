package org.hibernate.encryption.spi;

import java.security.Provider;
import java.util.List;

import javax.crypto.SecretKey;

import jakarta.annotation.Nullable;

import org.hibernate.Incubating;
import org.hibernate.encryption.internal.EncryptionOperations;

/// A single synchronous request for a master key. The key manager retains
/// ownership of the key and may release it as soon as `supply()` returns.
///
/// @since 8.1
@Incubating(since = "8.1")
public sealed interface KeyRequest permits KeyRequestImpl {
	/// The tenant identifier, or null for shared data.
	@Nullable String tenantIdentifier();

	/// The requested master key version.
	int version();

	/// Supply a 32-byte master key. Hibernate does not retain the array.
	void supply(byte[] masterKey);

	/// Supply a 256-bit master key, which may be non-extractable. The
	/// specified provider must support `HmacSHA256` with this key. For
	/// a non-extractable key the key manager must ensure the key size.
	/// Hibernate uses the provider only for derivation with the master key.
	void supply(SecretKey masterKey, Provider provider);

	// KeySource binds the manager to this method and never accepts a caller's request.
	private static EncryptionOperations request(
			KeyManager keyManager,
			@Nullable String tenant,
			int version,
			List<String> contexts
	) {
		return new KeyRequestImpl( tenant, version, contexts ).execute( keyManager );
	}
}
