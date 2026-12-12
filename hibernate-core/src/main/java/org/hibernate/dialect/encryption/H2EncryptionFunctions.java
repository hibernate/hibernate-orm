package org.hibernate.dialect.encryption;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import jakarta.annotation.Nullable;

import org.hibernate.Incubating;

import static org.hibernate.dialect.encryption.spi.EncryptionSupport.FORMAT_VERSION;

/// SQL functions for [org.hibernate.annotations.Encrypted] attributes on H2.
/// H2 stores the qualified names of these methods in its schema.
///
/// @since 8.1
@Incubating(since = "8.1")
public final class H2EncryptionFunctions {
	private H2EncryptionFunctions() {
	}

	private static final SecureRandom RANDOM = new SecureRandom();
	private static final int HEADER_SIZE = 2;
	private static final int BLOCK_SIZE = 16;
	private static final int TAG_SIZE = 32;
	private static final int DATA_OFFSET = HEADER_SIZE + BLOCK_SIZE;

	/// The first ciphertext block in the native format acts as the IV.
	/// We can generate it directly instead of encrypting a random block.
	public static @Nullable byte[] encrypt(
			@Nullable byte[] value,
			byte[] key,
			byte[] macKey,
			int keyVersion
	) throws GeneralSecurityException {
		if ( value == null ) {
			return null;
		}
		final var iv = new byte[BLOCK_SIZE];
		RANDOM.nextBytes( iv );
		final var cipher = Cipher.getInstance( "AES/CBC/PKCS5Padding" );
		cipher.init( Cipher.ENCRYPT_MODE, new SecretKeySpec( key, "AES" ), new IvParameterSpec( iv ) );
		final var result = new byte[DATA_OFFSET + cipher.getOutputSize( value.length ) + TAG_SIZE];
		result[0] = FORMAT_VERSION;
		result[1] = (byte) keyVersion;
		System.arraycopy( iv, 0, result, HEADER_SIZE, BLOCK_SIZE );
		final int length = DATA_OFFSET + cipher.doFinal( value, 0, value.length, result, DATA_OFFSET );
		final var mac = mac( macKey );
		mac.update( result, 0, length );
		mac.doFinal( result, length );
		return result;
	}

	/// Verify the header and authentication tag before decrypting the value.
	public static @Nullable byte[] decrypt(
			@Nullable byte[] stored,
			byte[] key,
			byte[] macKey,
			int keyVersion
	) throws GeneralSecurityException {
		if ( stored == null ) {
			return null;
		}
		final int length = stored.length - TAG_SIZE;
		if ( length < DATA_OFFSET + BLOCK_SIZE || stored[0] != FORMAT_VERSION || stored[1] != (byte) keyVersion ) {
			throw new GeneralSecurityException( "Invalid encrypted value" );
		}
		final var mac = mac( macKey );
		mac.update( stored, 0, length );
		if ( !MessageDigest.isEqual( mac.doFinal(), Arrays.copyOfRange( stored, length, stored.length ) ) ) {
			throw new GeneralSecurityException( "Invalid encrypted value" );
		}
		final var cipher = Cipher.getInstance( "AES/CBC/PKCS5Padding" );
		cipher.init(
				Cipher.DECRYPT_MODE,
				new SecretKeySpec( key, "AES" ),
				new IvParameterSpec( stored, HEADER_SIZE, BLOCK_SIZE )
		);
		return cipher.doFinal( stored, DATA_OFFSET, length - DATA_OFFSET );
	}

	/// Compute the blind index of a non-null value.
	public static @Nullable byte[] hmac(@Nullable byte[] value, byte[] key) throws GeneralSecurityException {
		return value == null ? null : mac( key ).doFinal( value );
	}

	private static Mac mac(byte[] key) throws GeneralSecurityException {
		final var mac = Mac.getInstance( "HmacSHA256" );
		mac.init( new SecretKeySpec( key, "HmacSHA256" ) );
		return mac;
	}
}
