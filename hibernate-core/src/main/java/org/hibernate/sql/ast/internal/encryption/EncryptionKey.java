package org.hibernate.sql.ast.internal.encryption;

import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.hibernate.AssertionFailure;
import org.hibernate.MappingException;
import org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial;
import org.hibernate.encryption.spi.EncryptionKeyProvider;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.charset.StandardCharsets.UTF_8;

/// The encryption key, supplied by the [EncryptionKeyProvider] once at boot, along
/// with the [key material][KeyMaterial] derived from it.
public final class EncryptionKey {
	private static final String MAC_KEY_INFO = "org.hibernate.encryption.mac";
	private static final String INDEX_KEY_INFO = "org.hibernate.encryption.index:";
	private static final int HMAC_BLOCK_SIZE = 64;

	private final String text;
	private final byte[] bytes;
	private final byte[] macKey;
	private final byte[] macInnerKey;
	private final byte[] macOuterKey;

	private EncryptionKey(String text, byte[] bytes) {
		this.text = text;
		this.bytes = bytes;
		this.macKey = hmacSha256( bytes, MAC_KEY_INFO.getBytes( US_ASCII ) );
		this.macInnerKey = pad( macKey, (byte) 0x36 );
		this.macOuterKey = pad( macKey, (byte) 0x5c );
	}

	/// The key supplied by the given provider
	public static EncryptionKey of(EncryptionKeyProvider provider) {
		final byte[] key = provider.getKey();
		//noinspection ConstantValue
		if ( key == null || key.length != 32 ) {
			throw new MappingException( "@Encrypted requires a 32-byte key, but " + provider.getClass().getName()
					+ " supplied " + ( key == null ? "no key" : "a " + key.length + "-byte key" ) );
		}
		final byte[] bytes = key.clone();
		return new EncryptionKey( Base64.getEncoder().encodeToString( bytes ), bytes );
	}

	/// The Base64 text of the key
	String text() {
		return text;
	}

	/// The given binary key material
	byte[] bytes(KeyMaterial material) {
		return switch ( material ) {
			case KEY -> bytes;
			case MAC_KEY -> macKey;
			case MAC_INNER_KEY -> macInnerKey;
			case MAC_OUTER_KEY -> macOuterKey;
			case BASE64_KEY -> throw new IllegalArgumentException( "The Base64 key is text" );
			case INDEX_KEY, INDEX_INNER_KEY, INDEX_OUTER_KEY ->
					throw new IllegalArgumentException( "The index key depends on the column" );
		};
	}

	/// The given key material of the blind index of the given column. The
	/// names are lowercased, so that the key does not change when the mapping
	/// changes only the case of a name.
	byte[] indexBytes(KeyMaterial material, String table, String column) {
		final String info = INDEX_KEY_INFO + table.toLowerCase( Locale.ROOT ) + ':' + column.toLowerCase( Locale.ROOT );
		final byte[] indexKey = hmacSha256( bytes, info.getBytes( UTF_8 ) );
		return switch ( material ) {
			case INDEX_KEY -> indexKey;
			case INDEX_INNER_KEY -> pad( indexKey, (byte) 0x36 );
			case INDEX_OUTER_KEY -> pad( indexKey, (byte) 0x5c );
			default -> throw new IllegalArgumentException( material + " is not index key material" );
		};
	}

	private static byte[] hmacSha256(byte[] key, byte[] message) {
		try {
			final var mac = Mac.getInstance( "HmacSHA256" );
			mac.init( new SecretKeySpec( key, "HmacSHA256" ) );
			return mac.doFinal( message );
		}
		catch (GeneralSecurityException e) {
			// Every Java platform supports HmacSHA256.
			throw new AssertionFailure( "HmacSHA256 is unavailable", e );
		}
	}

	/// The key padded to the block size of HMAC-SHA256, XORed with the given pad
	private static byte[] pad(byte[] key, byte pad) {
		final byte[] padded = Arrays.copyOf( key, HMAC_BLOCK_SIZE );
		for ( int i = 0; i < padded.length; i++ ) {
			padded[i] ^= pad;
		}
		return padded;
	}

	@Override
	public String toString() {
		return "EncryptionKey[****]";
	}
}
