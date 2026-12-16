package org.hibernate.encryption.internal;

import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.hibernate.HibernateException;
import org.hibernate.dialect.encryption.spi.EncryptionSupport.CiphertextFormat;

import static java.nio.ByteOrder.LITTLE_ENDIAN;
import static java.nio.charset.StandardCharsets.UTF_16LE;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.FORMAT_VERSION;

/// The bytes stored by the native encryption expressions. The first CBC
/// block of the common format acts as the IV, so we may generate it directly.
public enum Ciphertext implements CiphertextFormat {
	STANDARD,
	SQL_SERVER;

	private static final SecureRandom RANDOM = new SecureRandom();
	private static final int HEADER_SIZE = 2;
	private static final int BLOCK_SIZE = 16;
	private static final int TAG_SIZE = 32;
	private static final int SQL_SERVER_VERSION = 2;
	private static final int SQL_SERVER_MAGIC = 0xbaadf00d;
	private static final int SQL_SERVER_PREFIX = 8 + BLOCK_SIZE;

	@Override
	public Charset charset() {
		return this == SQL_SERVER ? UTF_16LE : UTF_8;
	}

	@Override
	public byte[] encrypt(byte[] value, byte[] key, byte[] macKey, int version) {
		if ( value == null ) {
			return null;
		}
		try {
			final var iv = randomBlock();
			final var cipher = cipher( Cipher.ENCRYPT_MODE, key, iv );
			final var input = this == SQL_SERVER ? sqlServerPayload( value ) : value;
			final int offset = ivOffset() + BLOCK_SIZE;
			final var result = new byte[offset + cipher.getOutputSize( input.length ) + TAG_SIZE];
			final var buffer = ByteBuffer.wrap( result ).order( LITTLE_ENDIAN );
			buffer.put( (byte) FORMAT_VERSION ).put( (byte) version );
			if ( this == SQL_SERVER ) {
				buffer.putInt( SQL_SERVER_VERSION );
			}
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

	private int ivOffset() {
		return HEADER_SIZE + (this == SQL_SERVER ? Integer.BYTES : 0);
	}

	// ENCRYPTBYPASSPHRASE v2 stores a little-endian version and an IV in
	// the clear. Its encrypted header precedes Hibernate's random prefix.
	private static byte[] sqlServerPayload(byte[] value) {
		if ( value.length > 7911 ) {
			throw new HibernateException( "Encrypted value exceeds SQL Server's 8000-byte limit" );
		}
		return ByteBuffer.allocate( SQL_SERVER_PREFIX + value.length ).order( LITTLE_ENDIAN )
				.putInt( SQL_SERVER_MAGIC ).putShort( (short) 0 )
				.putShort( (short) (BLOCK_SIZE + value.length) )
				.put( randomBlock() ).put( value ).array();
	}

	@Override
	public byte[] decrypt(byte[] stored, byte[] key, byte[] macKey, int version) {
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
			if ( this == SQL_SERVER
					&& ByteBuffer.wrap( stored ).order( LITTLE_ENDIAN ).getInt( HEADER_SIZE ) != SQL_SERVER_VERSION ) {
				throw invalid();
			}
			final var cipher = cipher( Cipher.DECRYPT_MODE, key, Arrays.copyOfRange( stored, ivOffset, offset ) );
			final var value = cipher.doFinal( stored, offset, length - offset );
			if ( this == SQL_SERVER ) {
				final var buffer = ByteBuffer.wrap( value ).order( LITTLE_ENDIAN );
				if ( value.length < SQL_SERVER_PREFIX || buffer.getInt() != SQL_SERVER_MAGIC
						|| buffer.getShort() != 0 || buffer.getShort() != value.length - 8 ) {
					throw invalid();
				}
				return Arrays.copyOfRange( value, SQL_SERVER_PREFIX, value.length );
			}
			return value;
		}
		catch (GeneralSecurityException e) {
			throw new HibernateException( "Invalid encrypted value", e );
		}
	}

	private static HibernateException invalid() {
		return new HibernateException( "Invalid encrypted value" );
	}

	private static byte[] randomBlock() {
		final var block = new byte[BLOCK_SIZE];
		RANDOM.nextBytes( block );
		return block;
	}

	private Cipher cipher(int mode, byte[] key, byte[] iv) throws GeneralSecurityException {
		final var cipher = Cipher.getInstance( "AES/CBC/PKCS5Padding" );
		final var aesKey = this == SQL_SERVER
				? MessageDigest.getInstance( "SHA-256" ).digest( Base64.getEncoder().encodeToString( key ).getBytes( UTF_16LE ) )
				: key;
		cipher.init( mode, new SecretKeySpec( aesKey, "AES" ), new IvParameterSpec( iv ) );
		return cipher;
	}

	public static byte[] hmac(byte[] value, byte[] key) {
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
