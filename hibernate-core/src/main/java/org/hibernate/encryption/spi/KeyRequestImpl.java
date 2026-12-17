package org.hibernate.encryption.spi;

import jakarta.annotation.Nullable;
import org.hibernate.MappingException;
import org.hibernate.encryption.internal.EncryptionKey;
import org.hibernate.encryption.internal.EncryptionOperations;

import javax.crypto.SecretKey;
import java.security.Provider;
import java.util.List;

final class KeyRequestImpl implements KeyRequest {
	private final @Nullable String tenant;
	private final int version;
	private final List<String> contexts;
	private @Nullable Thread owner = Thread.currentThread();
	private @Nullable EncryptionOperations result;

	KeyRequestImpl(@Nullable String tenant, int version, List<String> contexts) {
		this.tenant = tenant;
		this.version = version;
		this.contexts = List.copyOf( contexts );
	}

	@Override
	public @Nullable String tenantIdentifier() {
		return tenant;
	}

	@Override
	public int version() {
		return version;
	}

	@Override
	public void supply(byte[] masterKey) {
		claim();
		result = EncryptionKey.of( masterKey, tenant ).operations( version, contexts );
	}

	@Override
	public void supply(SecretKey masterKey, Provider provider) {
		claim();
		result = EncryptionKey.of( masterKey, provider, tenant ).operations( version, contexts );
	}

	private void claim() {
		if ( owner != Thread.currentThread() ) {
			throw new IllegalStateException( "Encryption key request is closed" );
		}
		owner = null;
	}

	EncryptionOperations execute(KeyManager keyManager) {
		try {
			keyManager.supplyKey( this );
			if ( result == null ) {
				throw new MappingException( "Key manager supplied no key" );
			}
			return result;
		}
		finally {
			owner = null;
			result = null;
		}
	}
}
