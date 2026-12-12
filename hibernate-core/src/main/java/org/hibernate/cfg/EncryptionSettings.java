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
	 * Used by the default
	 * {@link org.hibernate.encryption.spi.EncryptionKeyProvider},
	 * and ignored if {@link #ENCRYPTION_KEY_PROVIDER} is specified.
	 */
	String ENCRYPTION_KEY = "hibernate.encryption.key";

	/**
	 * An {@link org.hibernate.encryption.spi.EncryptionKeyProvider}
	 * supplying the master key, specified as an instance, a
	 * {@link Class}, or the name of a class.
	 * <p>
	 * By default, the key is given by {@link #ENCRYPTION_KEY}.
	 */
	String ENCRYPTION_KEY_PROVIDER = "hibernate.encryption.key_provider";
}
