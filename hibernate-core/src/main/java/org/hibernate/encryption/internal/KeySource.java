package org.hibernate.encryption.internal;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;

import jakarta.annotation.Nullable;

import org.hibernate.HibernateException;
import org.hibernate.encryption.spi.KeyManager;
import org.hibernate.encryption.spi.KeyRequest;
import org.hibernate.service.Service;

/// Bind the key manager to handles which return only versions or operations.
public final class KeySource implements Service {
	private final MethodHandle versions;
	private final MethodHandle request;

	public KeySource(KeyManager keyManager) {
		try {
			final var lookup = MethodHandles.lookup();
			final var constructor = MethodType.methodType( void.class, KeyManager.class );
			versions = lookup.findConstructor( KeyVersions.class, constructor ).bindTo( keyManager );
			final var method = lookup.findVirtual(
					KeyRequest.class,
					"request",
					MethodType.methodType( EncryptionOperations.class, KeyManager.class )
			);
			request = MethodHandles.insertArguments( method, 1, keyManager );
		}
		catch (ReflectiveOperationException e) {
			throw new HibernateException( "Could not initialize encryption key source", e );
		}
	}

	// Take a fresh snapshot for each factory or standalone rotation.
	public KeyVersions versions() {
		try {
			return (KeyVersions) versions.invokeExact();
		}
		catch (RuntimeException | Error e) {
			throw e;
		}
		catch (Throwable e) {
			throw new HibernateException( "Could not determine encryption key versions", e );
		}
	}

	public EncryptionOperations request(KeyRequest key) {
		try {
			return (EncryptionOperations) request.invokeExact( key );
		}
		catch (RuntimeException | Error e) {
			throw e;
		}
		catch (Throwable e) {
			throw new HibernateException( "Could not request an encryption key", e );
		}
	}

	public EncryptionOperations[] open(
			KeyVersions versions,
			@Nullable String tenant,
			List<String> contexts
	) {
		final var current = request( new KeyRequest( tenant, versions.current(), contexts ) );
		return versions.next() == null ? new EncryptionOperations[] { current }
				: new EncryptionOperations[] {
						current,
						request( new KeyRequest( tenant, versions.next(), contexts ) )
				};
	}
}
