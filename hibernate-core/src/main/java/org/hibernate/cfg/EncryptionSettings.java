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
	 * A Base64-encoded, randomly generated 32-byte encryption key, or a
	 * comma-separated list of versioned keys of the form
	 * <em>version</em>{@code :}<em>key</em>, the current key first, for
	 * example, {@code 2:<key>,1:<key>}. A key without a version has version 1.
	 * Values are encrypted using the current key, and decrypted using the key
	 * with the version stored with each value.
	 * <p>
	 * A key is a secret, not a human-chosen password. Supply it from
	 * a secret store and retain it for as long as data it encrypted
	 * must remain readable.
	 * <p>
	 * Used by the default
	 * {@link org.hibernate.encryption.spi.EncryptionKeyProvider},
	 * and ignored if {@link #ENCRYPTION_KEY_PROVIDER} is specified.
	 */
	String ENCRYPTION_KEY = "hibernate.encryption.key";

	/**
	 * A Base64-encoded, randomly generated 32-byte key from which the keys
	 * of {@linkplain org.hibernate.annotations.Encrypted#indexColumn blind
	 * indexes} are derived. Unlike the {@linkplain #ENCRYPTION_KEY encryption
	 * key}, it cannot be rotated. By default, it is the encryption key with
	 * version 1.
	 * <p>
	 * Used by the default
	 * {@link org.hibernate.encryption.spi.EncryptionKeyProvider},
	 * and ignored if {@link #ENCRYPTION_KEY_PROVIDER} is specified.
	 */
	String ENCRYPTION_INDEX_KEY = "hibernate.encryption.index_key";

	/**
	 * An {@link org.hibernate.encryption.spi.EncryptionKeyProvider}
	 * supplying the encryption keys, specified as an instance, a
	 * {@link Class}, or the name of a class.
	 * <p>
	 * By default, the keys are given by {@link #ENCRYPTION_KEY} and
	 * {@link #ENCRYPTION_INDEX_KEY}.
	 */
	String ENCRYPTION_KEY_PROVIDER = "hibernate.encryption.key_provider";
}
