package org.hibernate.encryption.spi;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.Incubating;
import org.hibernate.SPI;
import org.hibernate.SharedSessionContract;
import org.hibernate.service.Service;

import static org.hibernate.SPI.Role.IMPLEMENT;

/// Supplies the master keys for [@Encrypted][org.hibernate.annotations.Encrypted]
/// attributes, for example, from a secret store or key management service.
/// Hibernate derives keys for encryption, authentication, and blind indexes
/// from these keys.
///
/// By default, the key is supplied via
/// {@value org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY}
/// or a [key store][org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY_STORE].
/// Another implementation may be specified using
/// {@value org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY_PROVIDER},
/// or registered with the service registry.
///
/// @since 8.1
///
/// @see org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY
/// @see org.hibernate.cfg.EncryptionSettings#ENCRYPTION_KEY_PROVIDER
///
/// @author Gavin King
@Incubating(since = "8.1")
@SPI(IMPLEMENT)
@FunctionalInterface
public interface EncryptionKeyProvider extends Service {
	/// The version written before the switch, from 1 to 255. Defaults to 1.
	default int getCurrentVersion() {
		return 1;
	}

	/// The version written after the switch, or `null` when no rotation is
	/// planned. It must be distinct from the current version and in the
	/// range 1 to 255. Both versions apply to all tenants and must remain
	/// constant for the lifetime of the service.
	default @Nullable Integer getNextVersion() {
		return null;
	}

	/// Supply the 32-byte master key for the requested version.
	/// Hibernate requests shared keys when building the session factory
	/// and tenant keys on first use in each session. Hibernate derives
	/// a distinct key for each tenant even if the provider returns the
	/// same master key for every tenant.
	///
	/// @param tenantIdentifier the tenant identifier as returned by
	///        [SharedSessionContract#getTenantIdentifier()], or `null`
	///        for shared data
	/// @param version the [current][#getCurrentVersion()]
	///                or [next][#getNextVersion()] version
	@Nonnull
	byte[] getKey(@Nullable String tenantIdentifier, int version);
}
