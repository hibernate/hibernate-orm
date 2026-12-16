package org.hibernate.dialect.encryption;

import java.security.GeneralSecurityException;

import jakarta.annotation.Nullable;

import org.hibernate.Incubating;

/// SQL functions for [org.hibernate.annotations.Encrypted] attributes on H2.
/// H2 stores the qualified names of these methods in its schema.
///
/// @since 8.1
@Incubating(since = "8.1")
public final class H2EncryptionFunctions {
	private H2EncryptionFunctions() {
	}

	public static @Nullable byte[] encrypt(
			@Nullable byte[] value,
			byte[] key,
			byte[] macKey,
			int keyVersion
	) throws GeneralSecurityException {
		return StandardCiphertextFormat.INSTANCE.encrypt( value, key, macKey, keyVersion );
	}

	public static @Nullable byte[] decrypt(
			@Nullable byte[] stored,
			byte[] key,
			byte[] macKey,
			int keyVersion
	) throws GeneralSecurityException {
		return StandardCiphertextFormat.INSTANCE.decrypt( stored, key, macKey, keyVersion );
	}

	public static @Nullable byte[] hmac(@Nullable byte[] value, byte[] key) throws GeneralSecurityException {
		return CiphertextFormat.hmac( value, key );
	}
}
