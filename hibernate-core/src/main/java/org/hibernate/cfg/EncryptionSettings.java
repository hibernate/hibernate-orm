package org.hibernate.cfg;

import org.hibernate.Incubating;

/**
 * Settings related to database encryption of
 * {@link org.hibernate.annotations.Encrypted} attributes.
 *
 * @since 8.1
 *
 * @author Gavin King
 */
@Incubating(since = "8.1")
public interface EncryptionSettings {

	/**
	 * A Base64-encoded, randomly generated 32-byte master key from which
	 * Hibernate derives keys for encryption, authentication, and blind indexes.
	 * This is a secret, not a human-chosen password. Supply it from
	 * a secret store and retain it for as long as the encrypted data
	 * must remain readable.
	 * <p>
	 * An alternative to {@link #ENCRYPTION_KEY_STORE}.
	 * Ignored if {@link #ENCRYPTION_KEY_PROVIDER} is specified.
	 */
	String ENCRYPTION_KEY = "hibernate.encryption.key";

	/**
	 * The path to a Java {@link java.security.KeyStore} file holding the
	 * master key, for example, a PKCS12 file. The JDK detects the format.
	 * Specify {@link #ENCRYPTION_KEY_STORE_PASSWORD} and at least one of
	 * {@link #ENCRYPTION_KEY_ALIAS} and {@link #ENCRYPTION_TENANT_KEY_ALIAS}.
	 *
	 * @see org.hibernate.encryption.spi.EncryptionKeyProvider#fromKeyStore(java.security.KeyStore.Builder, String)
	 * @see org.hibernate.encryption.spi.EncryptionKeyProvider#fromKeyStore(java.security.KeyStore.Builder, String, String)
	 */
	String ENCRYPTION_KEY_STORE = "hibernate.encryption.key_store";

	/**
	 * The password used to open the {@linkplain #ENCRYPTION_KEY_STORE key store}
	 * and recover the secret key. Supply a string or a {@code char[]} at bootstrap.
	 */
	String ENCRYPTION_KEY_STORE_PASSWORD = "hibernate.encryption.key_store_password";

	/**
	 * The alias of a {@link java.security.KeyStore.SecretKeyEntry} holding
	 * an extractable 32-byte master key in the {@link #ENCRYPTION_KEY_STORE}.
	 * Required for shared encrypted data. Otherwise, this setting may be
	 * omitted when {@link #ENCRYPTION_TENANT_KEY_ALIAS} is specified.
	 * May contain {@code {tenant}} if all encrypted attributes are tenant-specific.
	 */
	String ENCRYPTION_KEY_ALIAS = "hibernate.encryption.key_alias";

	/**
	 * The alias of the master key for tenant-specific data in the
	 * {@link #ENCRYPTION_KEY_STORE}. The optional placeholder {@code {tenant}}
	 * is replaced by the tenant identifier. Defaults to {@link #ENCRYPTION_KEY_ALIAS}.
	 * This alias alone suffices when all encrypted attributes are tenant-specific.
	 */
	String ENCRYPTION_TENANT_KEY_ALIAS = "hibernate.encryption.tenant_key_alias";

	/**
	 * An {@link org.hibernate.encryption.spi.EncryptionKeyProvider}
	 * supplying the master key, specified as an instance, a
	 * {@link Class}, or the name of a class.
	 * <p>
	 * Takes precedence over {@link #ENCRYPTION_KEY} and {@link #ENCRYPTION_KEY_STORE}.
	 */
	String ENCRYPTION_KEY_PROVIDER = "hibernate.encryption.key_provider";
}
