package org.hibernate.encryption.spi;

import jakarta.annotation.Nullable;

import org.hibernate.Incubating;
import org.hibernate.SPI;

import static org.hibernate.SPI.Role.IMPLEMENT;

/// Supplies the master keys for [encrypted][org.hibernate.annotations.Encrypted]
/// attributes. Keys for encryption, authentication, and blind indexes are computed
/// using these master keys. Master keys should never be kept in code nor in plain text
/// configuration. Instead, a key manager may retrieve keys from a secret store or
/// an external key management service. Master keys are versioned, allowing key rotation. When
/// multi-tenancy is in use, each tenant may have its own master key, but this is
/// not required.
///
/// A simple default
/// [implementation][org.hibernate.encryption.internal.StandardKeyManager]
/// allows a master key to be specified via
/// {@value org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY}. During key rotation,
/// the next master key is set via
/// {@value org.hibernate.cfg.EncryptionSettings#ENCRYPTION_NEXT_KEY}. The version
/// of the current key is specified via
/// {@value org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY_VERSION} and defaults
/// to 1 so that it does not need to be specified when key rotation is not in use.
///
/// A much better built-in
/// [implementation][org.hibernate.encryption.internal.KeyStoreKeyManager]
/// integrates the {@link java.security.KeyStore}.
///
/// - The key store is identified by
///   {@value org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY_STORE}.
/// - Its password is specified using
///   {@value org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY_STORE_PASSWORD}.
///   The password should not be kept in code nor in plain text configuration.
/// - The alias of the master key is specified by
///   {@value org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY_ALIAS}.
/// - During key rotation, the alias of the next master key is specified by
///   {@value org.hibernate.cfg.EncryptionSettings#ENCRYPTION_NEXT_KEY_ALIAS}.
///
/// Select a custom strategy using
/// {@value org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY_MANAGER}.
///
/// @since 8.1
///
/// @see org.hibernate.annotations.Encrypted
/// @see org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY
/// @see org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY_MANAGER
/// @see java.security.KeyStore
///
/// @author Gavin King
@Incubating(since = "8.1")
@SPI(IMPLEMENT)
@FunctionalInterface
public interface KeyManager {
	/// The version number of the current master key when key rotation is
	/// in use, from 1 to 255, where the successor of 255 is 1. The version
	/// defaults to 1 so that it need not be specified explicitly when key
	/// rotation is not in use.
	///
	/// @return a master key version number between 1 and 255
	default int getCurrentVersion() {
		return 1;
	}

	/// The version number of the next master key during key rotation, or
	/// `null` when no key rotation is planned. It must be distinct from
	/// the current version and fall in the range 1 to 255. Defaults to
	/// `null`, indicating that the system is not in the process of key
	/// migration.
	///
	/// @return a master key version number between 1 and 255, or `null`
	///         when no key rotation is planned
	default @Nullable Integer getNextVersion() {
		return null;
	}

	/// Supply exactly one 256-bit master key before returning, either as
	/// {@linkplain KeyRequest#supply(byte[]) raw bytes} or as a
	/// [secret key and provider][KeyRequest#supply(javax.crypto.SecretKey, java.security.Provider)].
	/// Hibernate requests shared keys at bootstrap and tenant keys on
	/// first use in each session.
	void supplyKey(KeyRequest request);
}
