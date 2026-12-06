package org.hibernate.sql.ast.internal.encryption;

import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import jakarta.annotation.Nonnull;

import org.hibernate.AssertionFailure;
import org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial;

import static java.nio.charset.StandardCharsets.US_ASCII;

/// One version of the encryption key, along with the [key material][KeyMaterial]
/// derived from it.
final class EncryptionKey {
	private static final String MAC_KEY_INFO = "org.hibernate.encryption.mac";
	private static final int HMAC_BLOCK_SIZE = 64;

	private final int version;
	private final String text;
	private final byte[] bytes;
	private final byte[] macKey;
	private final byte[] macInnerKey;
	private final byte[] macOuterKey;

	EncryptionKey(int version, @Nonnull byte[] bytes) {
		this.version = version;
		this.text = Base64.getEncoder().encodeToString( bytes );
		this.bytes = bytes;
		this.macKey = hmacSha256( bytes, MAC_KEY_INFO.getBytes( US_ASCII ) );
		this.macInnerKey = pad( macKey, (byte) 0x36 );
		this.macOuterKey = pad( macKey, (byte) 0x5c );
	}

	/// The version of the key, stored with every value it encrypts
	int version() {
		return version;
	}

	/// The Base64 text of the key
	@Nonnull String text() {
		return text;
	}

	/// The given binary key material
	@Nonnull byte[] bytes(@Nonnull KeyMaterial material) {
		return switch ( material ) {
			case KEY -> bytes;
			case MAC_KEY -> macKey;
			case MAC_INNER_KEY -> macInnerKey;
			case MAC_OUTER_KEY -> macOuterKey;
			case BASE64_KEY -> throw new IllegalArgumentException( "The Base64 key is text" );
			case INDEX_KEY, INDEX_INNER_KEY, INDEX_OUTER_KEY ->
					throw new IllegalArgumentException( "The index key is not versioned" );
		};
	}

	static @Nonnull byte[] hmacSha256(@Nonnull byte[] key, @Nonnull byte[] message) {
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
	static @Nonnull byte[] pad(@Nonnull byte[] key, byte pad) {
		final byte[] padded = Arrays.copyOf( key, HMAC_BLOCK_SIZE );
		for ( int i = 0; i < padded.length; i++ ) {
			padded[i] ^= pad;
		}
		return padded;
	}

	@Override
	public @Nonnull String toString() {
		return "EncryptionKey[" + version + ",****]";
	}
}
