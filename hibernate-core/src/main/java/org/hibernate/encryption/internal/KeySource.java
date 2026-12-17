package org.hibernate.encryption.internal;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;

import jakarta.annotation.Nullable;

import org.hibernate.HibernateException;
import org.hibernate.context.spi.CurrentTenantIdentifierResolver;
import org.hibernate.encryption.spi.KeyManager;
import org.hibernate.encryption.spi.KeyRequest;
import org.hibernate.service.Service;

/// Bind the key manager to handles which return only versions or operations.
public final class KeySource implements Service {
	private static final MethodHandle VERSIONS;
	private static final MethodHandle REQUEST;

	static {
		try {
			final var lookup = MethodHandles.lookup();
			final var constructor = MethodType.methodType( void.class, KeyManager.class );
			VERSIONS = lookup.findConstructor( KeyVersions.class, constructor );
			final var signature = MethodType.methodType(
					EncryptionOperations.class,
					KeyManager.class,
					String.class,
					int.class,
					List.class
			);
			REQUEST = MethodHandles.privateLookupIn( KeyRequest.class, lookup )
					.findStatic( KeyRequest.class, "request", signature );
		}
		catch (ReflectiveOperationException e) {
			throw new ExceptionInInitializerError( e );
		}
	}

	private final Access access;
	private final MethodHandle versions;
	private final MethodHandle request;

	public KeySource(KeyManager keyManager, @Nullable CurrentTenantIdentifierResolver<Object> resolver) {
		access = new Access( resolver );
		versions = VERSIONS.bindTo( keyManager );
		request = REQUEST.bindTo( keyManager );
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

	private EncryptionOperations request(@Nullable String tenant, int version, List<String> contexts) {
		try {
			return (EncryptionOperations) request.invokeExact( tenant, version, contexts );
		}
		catch (RuntimeException | Error e) {
			throw e;
		}
		catch (Throwable e) {
			throw new HibernateException( "Could not request an encryption key", e );
		}
	}

	// Only the mapping and schema tooling obtain this object. The service
	// registry exposes versions, never a way to request arbitrary operations.
	public final class Access {
		private final @Nullable CurrentTenantIdentifierResolver<Object> resolver;

		private Access(@Nullable CurrentTenantIdentifierResolver<Object> resolver) {
			this.resolver = resolver;
		}

		// A later factory sharing the registry may add its own checks, but
		// must not disable the policy under which the key source was created.
		public void validateTenant(Object id, @Nullable CurrentTenantIdentifierResolver<Object> current) {
			if ( resolver != null && resolver != current ) {
				resolver.validateTenantIdentifier( id );
				if ( resolver.isRoot( id ) ) {
					throw new HibernateException( "A root tenant cannot access tenant-specific keys" );
				}
			}
			if ( current != null ) {
				current.validateTenantIdentifier( id );
			}
		}

		public EncryptionOperations[] open(
				KeyVersions versions,
				@Nullable String tenant,
				List<String> contexts
		) {
			final var current = request( tenant, versions.current(), contexts );
			return versions.next() == null ? new EncryptionOperations[] { current }
					: new EncryptionOperations[] { current, request( tenant, versions.next(), contexts ) };
		}
	}
}
