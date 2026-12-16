package org.hibernate.encryption.internal;

import java.security.GeneralSecurityException;
import java.util.List;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import jakarta.annotation.Nullable;

import org.hibernate.AssertionFailure;
import org.hibernate.MappingException;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hibernate.dialect.encryption.spi.EncryptionSupport.FORMAT_VERSION;

/// Derive a separate set of keys for each mapped context and tenant.
public final class EncryptionKey {
	private static final String TENANT_KEY_INFO = "org.hibernate.encryption.tenant:";
	private static final String ENCRYPTION_KEY_INFO = "org.hibernate.encryption.enc.v" + FORMAT_VERSION + ":";
	private static final String MAC_KEY_INFO = "org.hibernate.encryption.mac.v" + FORMAT_VERSION + ":";
	private static final String INDEX_KEY_INFO = "org.hibernate.encryption.index:";

	private final SecretKeySpec masterKey;

	private EncryptionKey(byte[] masterKey) {
		this.masterKey = new SecretKeySpec( masterKey, "HmacSHA256" );
	}

	public static EncryptionKey of(byte[] bytes, @Nullable String tenantIdentifier) {
		if ( bytes == null || bytes.length != 32 ) {
			throw new MappingException( "@Encrypted requires a 32-byte key, but the key manager supplied "
					+ ( bytes == null ? "no key" : "a " + bytes.length + "-byte key" ) );
		}
		final var masterKey = new EncryptionKey( bytes );
		return tenantIdentifier == null ? masterKey
				: new EncryptionKey( masterKey.derive( TENANT_KEY_INFO, tenantIdentifier ) );
	}

	/// Derive all mapped keys before releasing the master key.
	public EncryptionOperations operations(int version, List<String> contexts) {
		return new EncryptionOperations(
				version,
				derive( ENCRYPTION_KEY_INFO, contexts ),
				derive( MAC_KEY_INFO, contexts ),
				derive( INDEX_KEY_INFO, contexts )
		);
	}

	private byte[][] derive(String purpose, List<String> contexts) {
		return contexts.stream().map( context -> derive( purpose, context ) ).toArray( byte[][]::new );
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

	@Override
	public String toString() {
		return "EncryptionKey[****]";
	}
}
