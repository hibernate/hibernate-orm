package org.hibernate.cfg;

import org.hibernate.Incubating;

/** Settings for database encryption of {@link org.hibernate.annotations.Encrypted} attributes. */
@Incubating(since = "8.1")
public interface EncryptionSettings {

	/**
	 * A Base64-encoded, randomly generated 32-byte encryption key. This is a
	 * secret, not a human-chosen password. Supply it from a secret store and
	 * retain it for as long as the encrypted data must remain readable.
	 */
	String ENCRYPTION_KEY = "hibernate.encryption.key";
}
