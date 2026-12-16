package org.hibernate.encryption.internal;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;

import jakarta.annotation.Nullable;

import org.hibernate.HibernateException;
import org.hibernate.dialect.encryption.CiphertextFormat;
import org.hibernate.dialect.encryption.EncryptionOperations;
import org.hibernate.encryption.spi.KeyManagementService;
import org.hibernate.encryption.spi.KeyRequest;
import org.hibernate.service.Service;

/// In JVM mode even the bound handle accepts only a [KeyRequest.Jvm].
public final class KeySource implements Service {
	private final MethodHandle versions;
	private final MethodHandle request;

	public KeySource(KeyManagementService service, boolean jvm) {
		try {
			final var lookup = MethodHandles.lookup();
			final var constructor = MethodType.methodType( void.class, KeyManagementService.class );
			versions = lookup.findConstructor( KeyVersions.class, constructor ).bindTo( service );
			// Native Image needs a constant receiver type at each lookup.
			final var signature = MethodType.methodType( Object.class, KeyManagementService.class );
			final var method = jvm
					? lookup.findVirtual( KeyRequest.Jvm.class, "request", signature )
					: lookup.findVirtual( KeyRequest.class, "request", signature );
			request = MethodHandles.insertArguments( method, 1, service );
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

	@SuppressWarnings("unchecked")
	public <T> T request(KeyRequest<T> key) {
		try {
			return (T) request.invoke( key );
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
			CiphertextFormat format,
			List<String> contexts
	) {
		final var current = request( new KeyRequest.Jvm( tenant, versions.current(), format, contexts ) );
		return versions.next() == null ? new EncryptionOperations[] { current }
				: new EncryptionOperations[] {
						current,
						request( new KeyRequest.Jvm( tenant, versions.next(), format, contexts ) )
				};
	}
}
