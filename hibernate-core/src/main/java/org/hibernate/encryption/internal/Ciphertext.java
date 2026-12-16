package org.hibernate.encryption.internal;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.hibernate.HibernateException;

import static org.hibernate.dialect.encryption.spi.EncryptionSupport.FORMAT_VERSION;

/// Stored bytes are the format and key versions, a random IV, the CBC
/// ciphertext, and an HMAC-SHA256 authenticating all preceding bytes.
final class Ciphertext {
	private static final SecureRandom RANDOM = new SecureRandom();
	private static final int HEADER_SIZE = 2;
	private static final int BLOCK_SIZE = 16;
	private static final int TAG_SIZE = 32;

	private static final int OFFSET = HEADER_SIZE + BLOCK_SIZE;

	private Ciphertext() {
	}

	static byte[] encrypt(byte[] value, byte[] key, byte[] macKey, int version) {
		if ( value == null ) {
			return null;
		}
		try {
			final var iv = new byte[BLOCK_SIZE];
			RANDOM.nextBytes( iv );
			final var cipher = cipher( Cipher.ENCRYPT_MODE, key, iv );
			final var result = new byte[OFFSET + cipher.getOutputSize( value.length ) + TAG_SIZE];
			result[0] = FORMAT_VERSION;
			result[1] = (byte) version;
			System.arraycopy( iv, 0, result, HEADER_SIZE, BLOCK_SIZE );
			final int length = OFFSET + cipher.doFinal( value, 0, value.length, result, OFFSET );
			final var mac = mac( macKey );
			mac.update( result, 0, length );
			mac.doFinal( result, length );
			return result;
		}
		catch (GeneralSecurityException e) {
			throw new HibernateException( "Could not encrypt value", e );
		}
	}

	static byte[] decrypt(byte[] stored, byte[] key, byte[] macKey, int version) {
		if ( stored == null ) {
			return null;
		}
		try {
			final int length = stored.length - TAG_SIZE;
			if ( length < OFFSET + BLOCK_SIZE || (length - OFFSET) % BLOCK_SIZE != 0
					|| stored[0] != FORMAT_VERSION || stored[1] != (byte) version ) {
				throw invalid();
			}
			final var mac = mac( macKey );
			mac.update( stored, 0, length );
			if ( !MessageDigest.isEqual( mac.doFinal(), Arrays.copyOfRange( stored, length, stored.length ) ) ) {
				throw invalid();
			}
			final var cipher = cipher( Cipher.DECRYPT_MODE, key, Arrays.copyOfRange( stored, HEADER_SIZE, OFFSET ) );
			return cipher.doFinal( stored, OFFSET, length - OFFSET );
		}
		catch (GeneralSecurityException e) {
			throw new HibernateException( "Invalid encrypted value", e );
		}
	}

	private static HibernateException invalid() {
		return new HibernateException( "Invalid encrypted value" );
	}

	private static Cipher cipher(int mode, byte[] key, byte[] iv) throws GeneralSecurityException {
		final var cipher = Cipher.getInstance( "AES/CBC/PKCS5Padding" );
		cipher.init( mode, new SecretKeySpec( key, "AES" ), new IvParameterSpec( iv ) );
		return cipher;
	}

	static byte[] hmac(byte[] value, byte[] key) {
		try {
			return value == null ? null : mac( key ).doFinal( value );
		}
		catch (GeneralSecurityException e) {
			throw new HibernateException( "Could not compute blind index", e );
		}
	}

	private static Mac mac(byte[] key) throws GeneralSecurityException {
		final var mac = Mac.getInstance( "HmacSHA256" );
		mac.init( new SecretKeySpec( key, "HmacSHA256" ) );
		return mac;
	}
}
