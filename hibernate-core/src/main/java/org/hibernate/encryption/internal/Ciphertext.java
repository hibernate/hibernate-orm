package org.hibernate.encryption.internal;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HexFormat;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.HibernateException;
import org.hibernate.Internal;
import org.hibernate.exception.EncryptedValueException;

/// Stored bytes are the format and key versions, a random IV, the CBC
/// ciphertext, and an HMAC-SHA256 authenticating all preceding bytes.
public final class Ciphertext {
	static final int FORMAT_VERSION = 1;
	private static final int HEADER_SIZE = 2;
	private static final int BLOCK_SIZE = 16;
	private static final int TAG_SIZE = 32;

	private static final int OFFSET = HEADER_SIZE + BLOCK_SIZE;

	private Ciphertext() {
	}

	// Column sizing runs at native image build time. Only encryption needs the generator.
	@Internal
	public static final class Holder {
		private static final @Nonnull SecureRandom RANDOM = new SecureRandom();

		private Holder() {
		}
	}

	/// The two header bytes as hexadecimal digits for key rotation predicates.
	public static @Nonnull String header(int keyVersion) {
		final var hex = HexFormat.of();
		return hex.toHexDigits( (byte) FORMAT_VERSION ) + hex.toHexDigits( (byte) keyVersion );
	}

	/// The padding always adds at least one byte, even for a whole number of blocks.
	public static long length(long plaintextLength) {
		return OFFSET + ( plaintextLength / BLOCK_SIZE + 1 ) * BLOCK_SIZE + TAG_SIZE;
	}

	static @Nullable byte[] encrypt(
			@Nullable byte[] value,
			@Nonnull byte[] key,
			@Nonnull byte[] macKey,
			int version
	) {
		if ( value == null ) {
			return null;
		}
		try {
			final var iv = new byte[BLOCK_SIZE];
			Holder.RANDOM.nextBytes( iv );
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

	static int keyVersion(@Nonnull byte[] stored) {
		return stored.length < HEADER_SIZE ? 0 : Byte.toUnsignedInt( stored[1] );
	}

	static boolean hasVersion(@Nonnull byte[] stored, int version) {
		return stored.length >= HEADER_SIZE && stored[0] == FORMAT_VERSION && stored[1] == (byte) version;
	}

	static @Nullable byte[] decrypt(
			@Nullable byte[] stored,
			@Nonnull byte[] key,
			@Nonnull byte[] macKey,
			int version
	) {
		if ( stored == null ) {
			return null;
		}
		try {
			final int length = stored.length - TAG_SIZE;
			if ( length < OFFSET + BLOCK_SIZE || (length - OFFSET) % BLOCK_SIZE != 0
					|| !hasVersion( stored, version ) ) {
				throw new EncryptedValueException( "Invalid encrypted value" );
			}
			final var mac = mac( macKey );
			mac.update( stored, 0, length );
			if ( !MessageDigest.isEqual( mac.doFinal(), Arrays.copyOfRange( stored, length, stored.length ) ) ) {
				throw new EncryptedValueException( "Invalid encrypted value" );
			}
			final var cipher = cipher( Cipher.DECRYPT_MODE, key, Arrays.copyOfRange( stored, HEADER_SIZE, OFFSET ) );
			return cipher.doFinal( stored, OFFSET, length - OFFSET );
		}
		catch (GeneralSecurityException e) {
			throw new EncryptedValueException( "Invalid encrypted value", e );
		}
	}

	private static @Nonnull Cipher cipher(int mode, @Nonnull byte[] key, @Nonnull byte[] iv)
			throws GeneralSecurityException {
		final var cipher = Cipher.getInstance( "AES/CBC/PKCS5Padding" );
		cipher.init( mode, new SecretKeySpec( key, "AES" ), new IvParameterSpec( iv ) );
		return cipher;
	}

	static @Nullable byte[] hmac(@Nullable byte[] value, @Nonnull byte[] key) {
		try {
			return value == null ? null : mac( key ).doFinal( value );
		}
		catch (GeneralSecurityException e) {
			throw new HibernateException( "Could not compute blind index", e );
		}
	}

	private static @Nonnull Mac mac(@Nonnull byte[] key) throws GeneralSecurityException {
		final var mac = Mac.getInstance( "HmacSHA256" );
		mac.init( new SecretKeySpec( key, "HmacSHA256" ) );
		return mac;
	}
}
