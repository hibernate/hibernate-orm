package org.hibernate.dialect.encryption;

import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.hibernate.HibernateException;
import org.hibernate.Incubating;

import static java.nio.ByteOrder.LITTLE_ENDIAN;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.FORMAT_VERSION;

/// The bytes stored by the native encryption expressions. The first CBC
/// block of the common format acts as the IV, so we may generate it directly.
///
/// @since 8.1
@Incubating(since = "8.1")
public abstract sealed class CiphertextFormat permits StandardCiphertextFormat, SQLServerCiphertextFormat {
	private static final SecureRandom RANDOM = new SecureRandom();
	static final int HEADER_SIZE = 2;
	static final int BLOCK_SIZE = 16;
	private static final int TAG_SIZE = 32;

	CiphertextFormat() {
	}

	public abstract Charset charset();

	int ivOffset() {
		return HEADER_SIZE;
	}

	void writeHeader(ByteBuffer buffer) {
	}

	void checkHeader(ByteBuffer buffer) {
	}

	byte[] encode(byte[] value) {
		return value;
	}

	byte[] decode(byte[] value) {
		return value;
	}

	byte[] aesKey(byte[] key) throws GeneralSecurityException {
		return key;
	}

	final byte[] encrypt(byte[] value, byte[] key, byte[] macKey, int version) {
		if ( value == null ) {
			return null;
		}
		try {
			final var iv = randomBlock();
			final var cipher = cipher( Cipher.ENCRYPT_MODE, key, iv );
			final var input = encode( value );
			final int offset = ivOffset() + BLOCK_SIZE;
			final var result = new byte[offset + cipher.getOutputSize( input.length ) + TAG_SIZE];
			final var buffer = ByteBuffer.wrap( result ).order( LITTLE_ENDIAN );
			buffer.put( (byte) FORMAT_VERSION ).put( (byte) version );
			writeHeader( buffer );
			buffer.put( iv );
			final int length = offset + cipher.doFinal( input, 0, input.length, result, offset );
			final var mac = mac( macKey );
			mac.update( result, 0, length );
			mac.doFinal( result, length );
			return result;
		}
		catch (GeneralSecurityException e) {
			throw new HibernateException( "Could not encrypt value", e );
		}
	}

	final byte[] decrypt(byte[] stored, byte[] key, byte[] macKey, int version) {
		if ( stored == null ) {
			return null;
		}
		try {
			final int length = stored.length - TAG_SIZE;
			final int ivOffset = ivOffset();
			final int offset = ivOffset + BLOCK_SIZE;
			if ( length < offset + BLOCK_SIZE || (length - offset) % BLOCK_SIZE != 0
					|| stored[0] != FORMAT_VERSION || stored[1] != (byte) version ) {
				throw invalid();
			}
			final var mac = mac( macKey );
			mac.update( stored, 0, length );
			if ( !MessageDigest.isEqual( mac.doFinal(), Arrays.copyOfRange( stored, length, stored.length ) ) ) {
				throw invalid();
			}
			checkHeader( ByteBuffer.wrap( stored ).order( LITTLE_ENDIAN ) );
			final var cipher = cipher( Cipher.DECRYPT_MODE, key, Arrays.copyOfRange( stored, ivOffset, offset ) );
			return decode( cipher.doFinal( stored, offset, length - offset ) );
		}
		catch (GeneralSecurityException e) {
			throw new HibernateException( "Invalid encrypted value", e );
		}
	}

	static HibernateException invalid() {
		return new HibernateException( "Invalid encrypted value" );
	}

	static byte[] randomBlock() {
		final var block = new byte[BLOCK_SIZE];
		RANDOM.nextBytes( block );
		return block;
	}

	private Cipher cipher(int mode, byte[] key, byte[] iv) throws GeneralSecurityException {
		final var cipher = Cipher.getInstance( "AES/CBC/PKCS5Padding" );
		cipher.init( mode, new SecretKeySpec( aesKey( key ), "AES" ), new IvParameterSpec( iv ) );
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
