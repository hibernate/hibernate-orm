package org.hibernate.sql.ast.internal.encryption;

import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import jakarta.annotation.Nullable;

import org.hibernate.AssertionFailure;
import org.hibernate.MappingException;
import org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial;
import org.hibernate.encryption.spi.EncryptionKeyProvider;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.FORMAT_VERSION;

/// The master key supplied by the [EncryptionKeyProvider] or a key derived for one tenant.
/// Only the [key material][KeyMaterial] derived from it is bound to JDBC parameters.
public final class EncryptionKey {
	private static final String TENANT_KEY_INFO = "org.hibernate.encryption.tenant:";
	private static final String ENCRYPTION_KEY_INFO = "org.hibernate.encryption.enc.v" + FORMAT_VERSION + ":";
	private static final String MAC_KEY_INFO = "org.hibernate.encryption.mac.v" + FORMAT_VERSION + ":";
	private static final String INDEX_KEY_INFO = "org.hibernate.encryption.index:";
	private static final int HMAC_BLOCK_SIZE = 64;

	private final SecretKeySpec masterKey;

	private EncryptionKey(byte[] masterKey) {
		this.masterKey = new SecretKeySpec( masterKey, "HmacSHA256" );
	}

	/// The shared master key or the key derived for the given tenant.
	static EncryptionKey of(EncryptionKeyProvider provider, @Nullable String tenantIdentifier) {
		final byte[] key = provider.getKey( tenantIdentifier );
		//noinspection ConstantValue
		if ( key == null || key.length != 32 ) {
			throw new MappingException( "@Encrypted requires a 32-byte key, but " + provider.getClass().getName()
					+ " supplied " + ( key == null ? "no key" : "a " + key.length + "-byte key" ) );
		}
		final var masterKey = new EncryptionKey( key );
		return tenantIdentifier == null ? masterKey
				: new EncryptionKey( masterKey.derive( TENANT_KEY_INFO, tenantIdentifier ) );
	}

	/// The key material to bind as binary data or Base64 text.
	Object material(KeyMaterial material, String context) {
		final var key = switch ( material ) {
			case KEY, BASE64_KEY -> derive( ENCRYPTION_KEY_INFO, context );
			case MAC_KEY, MAC_INNER_KEY, MAC_OUTER_KEY -> derive( MAC_KEY_INFO, context );
			case INDEX_KEY, INDEX_INNER_KEY, INDEX_OUTER_KEY -> derive( INDEX_KEY_INFO, context );
		};
		return switch ( material ) {
			case BASE64_KEY -> Base64.getEncoder().encodeToString( key );
			case MAC_INNER_KEY, INDEX_INNER_KEY -> pad( key, (byte) 0x36 );
			case MAC_OUTER_KEY, INDEX_OUTER_KEY -> pad( key, (byte) 0x5c );
			default -> key;
		};
	}

	private byte[] derive(String purpose, String context) {
		try {
			final var mac = Mac.getInstance( "HmacSHA256" );
			mac.init( masterKey );
			return mac.doFinal( (purpose + context).getBytes( UTF_8 ) );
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
