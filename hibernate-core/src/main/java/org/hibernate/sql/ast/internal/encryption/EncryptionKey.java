package org.hibernate.sql.ast.internal.encryption;

import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import jakarta.annotation.Nullable;

import org.hibernate.AssertionFailure;
import org.hibernate.MappingException;
import org.hibernate.dialect.encryption.CiphertextFormat;
import org.hibernate.dialect.encryption.EncryptionOperations;
import org.hibernate.dialect.encryption.spi.EncryptionSupport.KeyMaterial;
import org.hibernate.encryption.spi.KeyManagementService;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.FORMAT_VERSION;

/// The master key supplied by the [KeyManagementService] or a key derived for one tenant.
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

	public static EncryptionKey of(byte[] bytes, @Nullable String tenantIdentifier) {
		if ( bytes == null || bytes.length != 32 ) {
			throw new MappingException( "@Encrypted requires a 32-byte key, but the key management service supplied "
					+ ( bytes == null ? "no key" : "a " + bytes.length + "-byte key" ) );
		}
		final var masterKey = new EncryptionKey( bytes );
		return tenantIdentifier == null ? masterKey
				: new EncryptionKey( masterKey.derive( TENANT_KEY_INFO, tenantIdentifier ) );
	}

	/// Derive all mapped JVM keys before releasing the master key.
	public EncryptionOperations operations(
			int version,
			CiphertextFormat format,
			List<String> contexts
	) {
		return new EncryptionOperations(
				version,
				format,
				derive( KeyMaterial.KEY, contexts ),
				derive( KeyMaterial.MAC_KEY, contexts ),
				derive( KeyMaterial.INDEX_KEY, contexts )
		);
	}

	private byte[][] derive(KeyMaterial material, List<String> contexts) {
		return contexts.stream().map( context -> derive( material, context ) ).toArray( byte[][]::new );
	}

	private byte[] derive(KeyMaterial material, String context) {
		return switch ( material ) {
			case HEADER, KEY_VERSION -> throw new AssertionFailure( "Unexpected key header" );
			case KEY, BASE64_KEY -> derive( ENCRYPTION_KEY_INFO, context );
			case MAC_KEY, MAC_INNER_KEY, MAC_OUTER_KEY -> derive( MAC_KEY_INFO, context );
			case INDEX_KEY, INDEX_INNER_KEY, INDEX_OUTER_KEY -> derive( INDEX_KEY_INFO, context );
		};
	}

	/// The key material to bind as binary data or Base64 text.
	Object material(KeyMaterial material, String context) {
		final var key = derive( material, context );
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
