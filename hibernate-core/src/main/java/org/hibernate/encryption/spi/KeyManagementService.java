package org.hibernate.encryption.spi;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Incubating;
import org.hibernate.SPI;
import org.hibernate.SharedSessionContract;
import org.hibernate.service.Service;

import static org.hibernate.SPI.Role.IMPLEMENT;

/// Supplies the master keys for [encrypted][org.hibernate.annotations.Encrypted]
/// attributes. Keys for encryption, authentication, and blind indexes are computed
/// using these master keys. Master keys are never be kept in code nor in plain text
/// configuration. Instead, this service acts as the facade for a secret store or
/// key management service. Master keys are versioned, allowing key rotation. When
/// multi-tenancy is in use, each tenant may have its own master key, but this is
/// not required.
///
/// A simple default
/// [implementation][org.hibernate.encryption.internal.StandardKeyManagementService]
/// allows a master key to be specified via
/// {@value org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY}. During key rotation,
/// the next master key is set via
/// {@value org.hibernate.cfg.EncryptionSettings#ENCRYPTION_NEXT_KEY}. The version
/// of the current key is specified via
/// {@value org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY_VERSION} and defaults
/// to 1 so that it does not need to be specified when key rotation is not in use.
///
/// A much better built-in
/// [implementation][org.hibernate.encryption.internal.KeyStoreKeyManagementService]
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
/// A custom implementation of this service interface may be selected using
/// {@value org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY_MANAGEMENT_SERVICE},
/// or registered with the service registry.
///
/// @since 8.1
///
/// @see org.hibernate.annotations.Encrypted
/// @see org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY
/// @see org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY_MANAGEMENT_SERVICE
/// @see java.security.KeyStore
///
/// @author Gavin King
@Incubating(since = "8.1")
@SPI(IMPLEMENT)
@FunctionalInterface
public interface KeyManagementService extends Service {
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

	/// Obtains the 32-byte master key for the given master key version
	/// and for the tenant with the given id.
	///
	/// - A shared master keys are requested when the session factory
	///   starts.
	/// - A tenant-specific master key is requested on first use in
	///   each session.
	///
	/// Distinct keys are assigned to each tenant even when the service
	/// returns the same master key for every tenant.
	///
	/// @param tenantIdentifier the tenant identifier as returned by
	///        [SharedSessionContract#getTenantIdentifier()], or `null`
	///        for shared data
	/// @param version the [current][#getCurrentVersion]
	///                or [next][#getNextVersion] version
	/// @return a master key with 32 bytes
	@Nonnull
	byte[] getKey(@Nullable String tenantIdentifier, int version);
}
