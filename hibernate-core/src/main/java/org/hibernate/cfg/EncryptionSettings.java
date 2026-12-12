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
	 * The path to a Java {@link java.security.KeyStore} file or an instance of
	 * {@link java.security.KeyStore.Builder}. For a file, specify
	 * {@link #ENCRYPTION_KEY_STORE_PASSWORD}. The JDK detects the file format.
	 * A builder supplies its own protection parameters.
	 * <p>
	 * Specify {@link #ENCRYPTION_KEY_ALIAS} together with this setting.
	 */
	String ENCRYPTION_KEY_STORE = "hibernate.encryption.key_store";

	/**
	 * The password used to open the {@linkplain #ENCRYPTION_KEY_STORE key store}
	 * and recover the secret key. Supply a string or a {@code char[]} at bootstrap.
	 * Ignored when {@link #ENCRYPTION_KEY_STORE} is a {@link java.security.KeyStore.Builder}.
	 */
	String ENCRYPTION_KEY_STORE_PASSWORD = "hibernate.encryption.key_store_password";

	/**
	 * The alias of a {@link java.security.KeyStore.SecretKeyEntry} holding
	 * an extractable 32-byte master key in the {@link #ENCRYPTION_KEY_STORE}.
	 */
	String ENCRYPTION_KEY_ALIAS = "hibernate.encryption.key_alias";

	/**
	 * An {@link org.hibernate.encryption.spi.EncryptionKeyProvider}
	 * supplying the master key, specified as an instance, a
	 * {@link Class}, or the name of a class.
	 * <p>
	 * Takes precedence over {@link #ENCRYPTION_KEY} and {@link #ENCRYPTION_KEY_STORE}.
	 */
	String ENCRYPTION_KEY_PROVIDER = "hibernate.encryption.key_provider";
}
