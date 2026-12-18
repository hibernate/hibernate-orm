package org.hibernate.encryption.internal;

import java.security.GeneralSecurityException;
import java.security.Provider;
import java.util.Arrays;
import java.util.List;

import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import org.hibernate.MappingException;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNull;
import static org.hibernate.encryption.internal.Ciphertext.FORMAT_VERSION;

/// Derive a separate set of keys for each mapped context and tenant.
public final class EncryptionKey {
	private static final @Nonnull String HMAC = "HmacSHA256";
	private static final @Nonnull String TENANT_KEY_INFO = "org.hibernate.encryption.tenant:";
	private static final @Nonnull String ENCRYPTION_KEY_INFO = "org.hibernate.encryption.enc.v" + FORMAT_VERSION + ":";
	private static final @Nonnull String MAC_KEY_INFO = "org.hibernate.encryption.mac.v" + FORMAT_VERSION + ":";
	private static final @Nonnull String INDEX_KEY_INFO = "org.hibernate.encryption.index:";

	// Used synchronously by one key request. doFinal() resets the MAC for the next context.
	private final @Nonnull Mac mac;

	private EncryptionKey(@Nonnull SecretKey key, @Nullable Provider provider) {
		try {
			mac = provider == null ? Mac.getInstance( HMAC ) : Mac.getInstance( HMAC, provider );
			mac.init( key );
		}
		catch (GeneralSecurityException e) {
			throw new MappingException( "Could not initialize HmacSHA256 with the @Encrypted key", e );
		}
	}

	public static @Nonnull EncryptionKey of(@Nonnull byte[] bytes, @Nullable String tenantIdentifier) {
		checkLength( bytes );
		return new EncryptionKey( new SecretKeySpec( bytes, HMAC ), null ).forTenant( tenantIdentifier );
	}

	public static @Nonnull EncryptionKey of(
			@Nonnull SecretKey key,
			@Nonnull Provider provider,
			@Nullable String tenantIdentifier
	) {
		if ( "RAW".equalsIgnoreCase( key.getFormat() ) ) {
			final var bytes = key.getEncoded();
			try {
				checkLength( bytes );
			}
			finally {
				if ( bytes != null ) {
					Arrays.fill( bytes, (byte) 0 );
				}
			}
		}
		return new EncryptionKey( key, requireNonNull( provider ) ).forTenant( tenantIdentifier );
	}

	private static void checkLength(@Nullable byte[] bytes) {
		if ( bytes == null || bytes.length != 32 ) {
			throw new MappingException( "@Encrypted requires a 32-byte key, but the key manager supplied "
					+ ( bytes == null ? "no key" : "a " + bytes.length + "-byte key" ) );
		}
	}

	private @Nonnull EncryptionKey forTenant(@Nullable String tenantIdentifier) {
		if ( tenantIdentifier == null ) {
			return this;
		}
		final var tenantKey = derive( TENANT_KEY_INFO, tenantIdentifier );
		try {
			return of( tenantKey, null );
		}
		finally {
			Arrays.fill( tenantKey, (byte) 0 );
		}
	}

	/// Derive all mapped keys before releasing the master key.
	public @Nonnull EncryptionOperations operations(int version, @Nonnull List<String> contexts) {
		return new EncryptionOperations(
				version,
				derive( ENCRYPTION_KEY_INFO, contexts ),
				derive( MAC_KEY_INFO, contexts ),
				derive( INDEX_KEY_INFO, contexts )
		);
	}

	private @Nonnull byte[][] derive(@Nonnull String purpose, @Nonnull List<String> contexts) {
		return contexts.stream().map( context -> derive( purpose, context ) ).toArray( byte[][]::new );
	}

	private @Nonnull byte[] derive(@Nonnull String purpose, @Nonnull String context) {
		return mac.doFinal( (purpose + context).getBytes( UTF_8 ) );
	}

	@Override
	public @Nonnull String toString() {
		return "EncryptionKey[****]";
	}
}
